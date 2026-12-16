//! XDesk video v1. One key and replay counter span TCP, UDP and format changes.
use super::*;
use std::ffi::c_void;
use std::io;
use std::net::{SocketAddr, UdpSocket};

const READY: u8 = 41;
const STOP: u8 = 42;
const PATH_OK: u8 = 44;
const HEALTH: u8 = 47;
const OPTIONS: u8 = 50;
const DIRECT_UDP: u8 = 1;
const MOONLIGHT: u8 = 4;
const OPUS: u8 = 8;
const EXTENDED_PROBE: u8 = 16;
const CAPS: u8 = DIRECT_UDP | MOONLIGHT | OPUS | EXTENDED_PROBE;
extern "C" {
    fn xd_new() -> *mut c_void;
    fn xd_free(q: *mut c_void);
    fn xd_push(q: *mut c_void, packet: *const u8, len: usize, dst: *mut u8, cap: usize) -> i32;
    fn xd_repaired(q: *mut c_void) -> i32;
    fn xd_open(key: *const u8, aad: *const u8, data: *mut u8, n: usize) -> i32;
    fn opus_decoder_create(rate: i32, channels: i32, err: *mut i32) -> *mut c_void;
    fn opus_decoder_destroy(d: *mut c_void);
    fn opus_decode(
        d: *mut c_void,
        data: *const u8,
        n: i32,
        out: *mut i16,
        frames: i32,
        fec: i32,
    ) -> i32;
}
struct Opus(*mut c_void);
impl Drop for Opus {
    fn drop(&mut self) {
        unsafe { opus_decoder_destroy(self.0) }
    }
}
struct Queue(*mut c_void);
impl Drop for Queue {
    fn drop(&mut self) {
        unsafe { xd_free(self.0) }
    }
}
pub(super) fn key(token: &str, phone: &str, receiver: &str) -> [u8; 32] {
    let mut mac = Hmac::<Sha256>::new_from_slice(token.as_bytes()).unwrap();
    mac.update(format!("xdesx-video-v1\n{phone}\n{receiver}").as_bytes());
    mac.finalize().into_bytes().into()
}
fn control(kind: u8, data: &[u8]) {
    out(Out::Media(kind, data.to_vec()))
}
struct Wire {
    key: [u8; 32],
    format: Option<[u8; 13]>,
    counter: u64,
    need_key: bool,
}
impl Wire {
    fn open(&mut self, pts: u64, flags: u8, mut bytes: Vec<u8>) -> Option<Vec<u8>> {
        let Some(format) = self.format else {
            return Some(bytes);
        };
        if bytes.len() <= 24 {
            return None;
        }
        let index = u64::from_be_bytes(bytes[..8].try_into().unwrap());
        if index <= self.counter {
            return None;
        }
        let mut aad = [0; 22];
        aad[..13].copy_from_slice(&format);
        aad[13..21].copy_from_slice(&pts.to_be_bytes());
        aad[21] = flags;
        // CryptoKit validates the tag before writing plaintext into the packet.
        if unsafe {
            xd_open(
                self.key.as_ptr(),
                aad.as_ptr(),
                bytes.as_mut_ptr(),
                bytes.len(),
            )
        } != 1
        {
            return None;
        }
        self.counter = index;
        bytes.truncate(bytes.len() - 24);
        Some(bytes)
    }
    fn frame(&mut self, s: &Sinks, pts: u64, flags: u8, bytes: Vec<u8>) -> bool {
        if self.need_key && flags & 3 == 0 {
            s.keyframe.store(true, Ordering::Relaxed);
            return false;
        }
        if let Some(data) = self.open(pts, flags, bytes) {
            if flags & 1 == 0 {
                s.picture.store(true, Ordering::Release);
                crate::stats::received(pts)
            }
            if Reservation::new(&s.budget, data.capacity()).is_some_and(|budget| {
                s.video
                    .try_send(Video::Data(data, Instant::now(), pts, budget))
                    .is_ok()
            }) {
                if flags & 2 != 0 {
                    self.need_key = false
                }
                return true;
            }
        }
        self.need_key = true;
        s.keyframe.store(true, Ordering::Relaxed);
        false
    }
}
struct Lane {
    id: [u8; 4],
    active: Arc<AtomicBool>,
    stop: Arc<AtomicBool>,
    thread: Option<std::thread::JoinHandle<()>>,
}
impl Drop for Lane {
    fn drop(&mut self) {
        self.stop.store(true, Ordering::Release);
        if let Some(t) = self.thread.take() {
            let _ = t.join();
        }
    }
}
pub(super) struct Media {
    local: SocketAddr,
    peer: SocketAddr,
    wire: Arc<Mutex<Wire>>,
    lane: Option<Lane>,
    opus: Option<Opus>,
    configured: bool,
}
impl Media {
    pub(super) fn new(local: SocketAddr, peer: SocketAddr, key: [u8; 32]) -> Self {
        Self {
            local,
            peer,
            wire: Arc::new(Mutex::new(Wire {
                key,
                format: None,
                counter: 0,
                need_key: false,
            })),
            lane: None,
            opus: None,
            configured: false,
        }
    }
    pub(super) fn format(&mut self, p: &[u8]) -> bool {
        self.lane = None;
        self.configured = false;
        let mut w = self.wire.lock().unwrap();
        if p.len() == 13 {
            w.format = Some(p.try_into().unwrap());
            control(OPTIONS, &[CAPS]);
        } else if p.len() != 8 || w.format.is_some() {
            return false;
        }
        w.need_key = false;
        true
    }
    pub(super) fn tcp(&mut self, p: &[u8], s: &Sinks) {
        if self
            .lane
            .as_ref()
            .is_some_and(|l| l.active.load(Ordering::Acquire))
            || p[8] & 1 != 0
        {
            self.lane = None;
        }
        let ok = self.wire.lock().unwrap().frame(
            s,
            u64::from_be_bytes(p[..8].try_into().unwrap()),
            p[8],
            p[9..].to_vec(),
        );
        if p[8] & 3 != 0 {
            self.configured = ok;
        }
    }
    pub(super) fn audio(&mut self, p: &[u8], s: &Sinks) {
        if self.opus.is_none() {
            let ptr = unsafe { opus_decoder_create(48000, 2, std::ptr::null_mut()) };
            if ptr.is_null() {
                control(OPTIONS, &[CAPS & !OPUS]);
                return;
            }
            self.opus = Some(Opus(ptr));
            eprintln!("Opus 48 kHz stereo");
        }
        let mut pcm = vec![0i16; 480];
        if unsafe {
            opus_decode(
                self.opus.as_ref().unwrap().0,
                p[8..].as_ptr(),
                (p.len() - 8) as i32,
                pcm.as_mut_ptr(),
                240,
                0,
            )
        } == 240
        {
            s.audio
                .push(u64::from_be_bytes(p[..8].try_into().unwrap()), pcm);
        } else {
            self.opus = None;
            control(OPTIONS, &[CAPS & !OPUS]);
        }
    }
    pub(super) fn signal(&mut self, kind: u8, p: &[u8], s: &Sinks) {
        if matches!(kind, 42 | 45) {
            if let Some(l) = &self.lane {
                if p == l.id {
                    if kind == 42 {
                        self.lane = None;
                    } else {
                        l.active.store(true, Ordering::Release)
                    }
                }
            }
            return;
        }
        if p.len() != 6 {
            return;
        }
        let id: [u8; 4] = p[..4].try_into().unwrap();
        if kind != 52 || !self.configured || self.wire.lock().unwrap().format.is_none() {
            control(STOP, &id);
            return;
        }
        self.lane = None;
        let port = u16::from_be_bytes([p[4], p[5]]);
        match self.start(id, port, s.clone()) {
            Ok(l) => self.lane = Some(l),
            Err(e) => {
                eprintln!("UDP: {e}");
                control(STOP, &id)
            }
        }
    }
    fn start(&self, id: [u8; 4], port: u16, s: Sinks) -> io::Result<Lane> {
        let mut addr = self.local;
        addr.set_port(0);
        let socket = UdpSocket::bind(addr)?;
        let mut peer = self.peer;
        peer.set_port(port);
        socket.connect(peer)?;
        socket.set_read_timeout(Some(Duration::from_millis(12)))?;
        let mut cookie = [0u8; 16];
        std::fs::File::open("/dev/urandom")?.read_exact(&mut cookie)?;
        let mut ready = id.to_vec();
        ready.extend(socket.local_addr()?.port().to_be_bytes());
        ready.extend(cookie);
        let active = Arc::new(AtomicBool::new(false));
        let stop = Arc::new(AtomicBool::new(false));
        let mut lane = Lane {
            id,
            active: active.clone(),
            stop: stop.clone(),
            thread: None,
        };
        let wire = self.wire.clone();
        lane.thread = Some(
            std::thread::Builder::new()
                .name("moonlight".into())
                .spawn(move || receive(socket, id, cookie, wire, active, stop, s))?,
        );
        control(READY, &ready);
        Ok(lane)
    }
}

fn receive(
    socket: UdpSocket,
    id: [u8; 4],
    cookie: [u8; 16],
    wire: Arc<Mutex<Wire>>,
    active: Arc<AtomicBool>,
    stop: Arc<AtomicBool>,
    s: Sinks,
) {
    let q = Queue(unsafe { xd_new() });
    if !q.0.is_null() {
        let mut buf = [0u8; 1201];
        let mut frame = vec![0; 4 * 255 * 1152];
        let mut verified = false;
        let mut next = 0u32;
        let mut pulse = 0;
        let mut progress = Instant::now();
        let mut report = progress;
        let mut prev = 0;
        let (mut frames, mut gaps, mut rejected, mut skipped) = (0, 0, 0, 0);
        while !stop.load(Ordering::Acquire) {
            let running = active.load(Ordering::Acquire);
            if progress.elapsed() > Duration::from_millis(if running { 1500 } else { 4000 }) {
                break;
            }
            if running && report.elapsed() >= Duration::from_secs(2) {
                let total = unsafe { xd_repaired(q.0) };
                let repaired = total - prev;
                prev = total;
                let mut data = id.to_vec();
                for n in [0i32, frames, repaired, gaps, rejected, skipped] {
                    data.extend(n.to_be_bytes())
                }
                control(HEALTH, &data);
                eprintln!("Moonlight frames={frames} recovered={repaired} gaps={gaps} rejected={rejected} skipped={skipped}");
                (frames, gaps, rejected, skipped) = (0, 0, 0, 0);
                report = Instant::now();
            }
            let n = match socket.recv(&mut buf) {
                Ok(n) => n,
                Err(e)
                    if matches!(
                        e.kind(),
                        io::ErrorKind::WouldBlock | io::ErrorKind::TimedOut
                    ) =>
                {
                    continue
                }
                Err(_) => break,
            };
            if n < 16 || buf[..16] != cookie {
                continue;
            }
            if !verified && n == 16 {
                verified = true;
                control(PATH_OK, &id);
                progress = Instant::now();
                continue;
            }
            if !verified {
                continue;
            }
            // The TCP START may trail the first datagram. Leave it queued while waiting.
            if !active.load(Ordering::Acquire) {
                if n == 16 {
                    continue;
                }
                while !active.load(Ordering::Acquire)
                    && !stop.load(Ordering::Acquire)
                    && progress.elapsed() < Duration::from_secs(4)
                {
                    std::thread::sleep(Duration::from_millis(1))
                }
                if !active.load(Ordering::Acquire) {
                    break;
                }
            }
            if n == 24 && buf[16..20] == next.to_be_bytes() {
                let seq = u32::from_be_bytes(buf[20..24].try_into().unwrap());
                if seq > pulse {
                    progress = Instant::now();
                    pulse = seq
                }
                continue;
            }
            if n != 1200 {
                continue;
            }
            let size = unsafe { xd_push(q.0, buf.as_ptr(), n, frame.as_mut_ptr(), frame.len()) };
            if size <= 16 {
                continue;
            }
            let num = u32::from_le_bytes(buf[36..40].try_into().unwrap());
            let flags = if frame[3] == 2 { 2 } else { 0 };
            let pts = u64::from_be_bytes(frame[8..16].try_into().unwrap());
            let mut w = wire.lock().unwrap();
            if num != next.wrapping_add(1) {
                gaps += 1;
                w.need_key = true
            }
            next = num;
            if w.need_key && flags == 0 {
                skipped += 1;
                s.keyframe.store(true, Ordering::Relaxed);
                continue;
            }
            if w.frame(&s, pts, flags, frame[16..size as usize].to_vec()) {
                frames += 1;
                progress = Instant::now()
            } else {
                rejected += 1
            }
        }
    }
    if !stop.load(Ordering::Acquire) {
        control(STOP, &id);
        s.keyframe.store(true, Ordering::Relaxed);
        eprintln!("Moonlight stalled, returning to TCP");
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    #[test]
    fn burst_budget_releases_on_drop() {
        let used = Arc::default();
        let held = Reservation::new(&used, 32 << 20).unwrap();
        assert!(Reservation::new(&used, 1).is_none());
        drop(held);
        assert!(Reservation::new(&used, 1).is_some());
    }
    #[test]
    fn java_video_wire_interop() {
        // Generated with the Android VideoWire.seal fixture (AVC 1280x818, epoch 5).
        let mut wire = Wire {
            key: key("fixture", &"a".repeat(64), &"b".repeat(64)),
            format: Some([104, 50, 54, 52, 5, 0, 3, 50, 0, 0, 0, 5, 0]),
            counter: 0,
            need_key: false,
        };
        let packet = vec![
            0, 0, 0, 0, 0, 0, 0, 1, 70, 178, 157, 139, 68, 88, 253, 65, 31, 168, 68, 229, 155, 28,
            36, 204, 120, 164, 64, 89,
        ];
        assert!(wire.open(1234568, 2, packet.clone()).is_none());
        assert!(wire.open(1234567, 0, packet.clone()).is_none());
        assert_eq!(wire.counter, 0);
        assert_eq!(
            wire.open(1234567, 2, packet.clone()),
            Some(vec![1, 2, 3, 4])
        );
        assert!(wire.open(1234567, 2, packet).is_none());
    }
    #[test]
    fn legacy_then_sealed_cannot_downgrade() {
        let addr = "127.0.0.1:1234".parse().unwrap();
        let mut m = Media::new(addr, addr, [0; 32]);
        assert!(m.format(&[0; 8]));
        assert_eq!(m.wire.lock().unwrap().open(0, 0, vec![4]), Some(vec![4]));
        assert!(m.format(&[0; 13]));
        assert!(!m.format(&[0; 8]));
    }
}
