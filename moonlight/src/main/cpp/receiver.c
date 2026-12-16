// SPDX-License-Identifier: GPL-3.0-only
#include "Limelight-internal.h"
#include "receiver.h"
struct Receiver {
    RTP_VIDEO_QUEUE queue;
    size_t used;
    uint8_t bytes[4 * 255 * ML_PAYLOAD];
};

void queueRtpPacket(PRTP_VIDEO_QUEUE q, PRTPV_QUEUE_ENTRY entry) {
    Receiver* r = (Receiver*)q;
    if (r->used <= sizeof(r->bytes) - ML_PAYLOAD) {
        memcpy(r->bytes + r->used, (uint8_t*)entry->packet + 32, ML_PAYLOAD);
        r->used += ML_PAYLOAD;
    } else r->used = SIZE_MAX;
    free(entry->packet);
}

Receiver* xd_new(void) {
    Receiver* r = calloc(1, sizeof(*r));
    if (r) RtpvInitializeQueue(&r->queue);
    return r;
}

void xd_free(Receiver* r) {
    if (!r) return;
    RtpvCleanupQueue(&r->queue);
    free(r);
}

// The 16-byte per-offer cookie has already been checked. The NV fields are
// little endian on all supported Android and macOS targets. Reject inconsistent shard maps
// before passing a packet to the upstream queue, whose assertions are debug-only.
int xd_push(Receiver* r, const uint8_t* src, size_t len, uint8_t* dst, size_t cap) {
    if (!r || len < 16 + ML_PACKET) return 0;
    RTP_VIDEO_QUEUE* q = &r->queue;
    uint8_t* mem = malloc(ML_PACKET + sizeof(RTPV_QUEUE_ENTRY));
    if (!mem) return 0;
    memcpy(mem, src+16, ML_PACKET);
    RTP_PACKET* p = (RTP_PACKET*)mem;
    NV_VIDEO_PACKET* nv = (NV_VIDEO_PACKET*)(mem + 16);
    p->sequenceNumber = ntohs(p->sequenceNumber);
    p->timestamp = ntohl(p->timestamp);
    unsigned count = nv->fecInfo >> 22, index = (nv->fecInfo >> 12) & 1023;
    unsigned pct = (nv->fecInfo >> 4) & 255, parity = (count*pct+99)/100;
    unsigned block = (nv->multiFecBlocks >> 4) & 3, last = nv->multiFecBlocks >> 6;
    if (p->header != 0x90 || p->packetType != 0 || count == 0 || count+parity > 255 ||
        (pct != 20 && pct != 0) || index >= count+parity || block > last ||
        (nv->multiFecBlocks & 15) || (nv->fecInfo & 15)) goto reject;
    if (q->currentFrameNumber == nv->frameIndex) {
        if ((q->pendingFecBlockList.count || q->completedFecBlockList.count) &&
            last != q->multiFecLastBlockNumber) goto reject;
        if (q->pendingFecBlockList.count && block == q->multiFecCurrentBlockNumber &&
            (count != q->bufferDataPackets || pct != q->fecPercentage ||
             U16(p->sequenceNumber-index) != q->bufferLowestSequenceNumber)) goto reject;
    }
    r->used = 0;
    if (RtpvAddPacket(q,p,ML_PACKET,(PRTPV_QUEUE_ENTRY)(mem+ML_PACKET)) != RTPF_RET_QUEUED)
        goto reject;
    // The queue now owns mem, even if it submitted (and freed) the entire frame.
    if (!r->used || r->used > sizeof(r->bytes)) return 1;
    unsigned tail = r->bytes[4] | (r->bytes[5] << 8);
    if (!tail || tail > ML_PAYLOAD || r->bytes[0] != 1 ||
        (r->bytes[3] != 1 && r->bytes[3] != 2)) return 1;
    size_t n = r->used - ML_PAYLOAD + tail;
    if (n < 16 + 24 || n > cap) return 1;
    if (dst) memcpy(dst, r->bytes, n);
    return (int)n;
reject:
    free(mem);
    return 0;
}

int xd_repaired(Receiver* r) {
    return r ? atomic_load(&r->queue.stats.packetCountFecRecovered) : 0;
}

const uint8_t* xd_frame(const Receiver* r) {
    return r->bytes;
}
