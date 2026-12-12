#include "g711.h"

static const int16_t kBias = 0x84;
static const int16_t kClip = 32635;

uint8_t linearToMulaw(int16_t sample) {
    int sign = (sample >> 8) & 0x80;
    if (sign) sample = static_cast<int16_t>(-sample);
    if (sample > kClip) sample = kClip;
    sample = static_cast<int16_t>(sample + kBias);
    int exponent = 7;
    for (int mask = 0x4000; (sample & mask) == 0 && exponent > 0; mask >>= 1) {
        --exponent;
    }
    int mantissa = (sample >> (exponent + 3)) & 0x0F;
    uint8_t mulaw = static_cast<uint8_t>(~(sign | (exponent << 4) | mantissa));
    return mulaw;
}

int16_t mulawToLinear(uint8_t mulaw) {
    mulaw = static_cast<uint8_t>(~mulaw);
    int sign = mulaw & 0x80;
    int exponent = (mulaw >> 4) & 0x07;
    int mantissa = mulaw & 0x0F;
    int sample = ((mantissa << 3) + kBias) << exponent;
    sample -= kBias;
    return static_cast<int16_t>(sign ? -sample : sample);
}
