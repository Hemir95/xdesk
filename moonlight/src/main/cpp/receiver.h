// SPDX-License-Identifier: GPL-3.0-only
#pragma once
#include <stddef.h>
#include <stdint.h>

typedef struct Receiver Receiver;
Receiver* xd_new(void);
void xd_free(Receiver* r);
// 0 invalid, 1 incomplete, otherwise the length of an assembled access unit.
// With dst == NULL, read xd_frame before pushing the next packet.
int xd_push(Receiver* r, const uint8_t* src, size_t len, uint8_t* dst, size_t cap);
const uint8_t* xd_frame(const Receiver* r);
int xd_repaired(Receiver* r);
