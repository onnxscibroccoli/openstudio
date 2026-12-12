#pragma once
#include <cstdint>

uint8_t linearToMulaw(int16_t sample);
int16_t mulawToLinear(uint8_t mulaw);
