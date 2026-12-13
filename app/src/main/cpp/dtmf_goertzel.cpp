#include "dtmf_goertzel.h"

#include <cmath>
#include <cstddef>

#ifndef M_PI
#define M_PI 3.14159265358979323846
#endif

namespace {

constexpr int kFrame = 205;
const double kRows[4] = {697.0, 770.0, 852.0, 941.0};
const double kCols[4] = {1209.0, 1336.0, 1477.0, 1633.0};
const char kMap[4][4] = {
    {'1', '2', '3', 'A'},
    {'4', '5', '6', 'B'},
    {'7', '8', '9', 'C'},
    {'*', '0', '#', 'D'},
};

double binPower(const int16_t* pcm, int count, double freq, int sampleRate) {
    const double coeff = 2.0 * std::cos(2.0 * M_PI * freq / static_cast<double>(sampleRate));
    double s0 = 0.0;
    double s1 = 0.0;
    double s2 = 0.0;
    for (int i = 0; i < count; ++i) {
        const double x = static_cast<double>(pcm[i]) / 32768.0;
        s0 = x + coeff * s1 - s2;
        s2 = s1;
        s1 = s0;
    }
    return s1 * s1 + s2 * s2 - coeff * s1 * s2;
}

int detectFrame(const int16_t* pcm, int count, int sampleRate) {
    double energy = 0.0;
    for (int i = 0; i < count; ++i) {
        const double sample = static_cast<double>(pcm[i]) / 32768.0;
        energy += sample * sample;
    }
    if (energy < count * 0.00001) return 0;
    double rowPower[4];
    double colPower[4];
    double total = 0.0;
    int row = 0;
    int col = 0;
    for (int i = 0; i < 4; ++i) {
        rowPower[i] = binPower(pcm, count, kRows[i], sampleRate);
        colPower[i] = binPower(pcm, count, kCols[i], sampleRate);
        total += rowPower[i] + colPower[i];
        if (rowPower[i] > rowPower[row]) row = i;
        if (colPower[i] > colPower[col]) col = i;
    }
    double secondRow = 0.0;
    double secondCol = 0.0;
    for (int i = 0; i < 4; ++i) {
        if (i != row && rowPower[i] > secondRow) secondRow = rowPower[i];
        if (i != col && colPower[i] > secondCol) secondCol = colPower[i];
    }
    if (total <= 0.0 || rowPower[row] + colPower[col] < energy * count * 0.35) return 0;
    if (rowPower[row] < total * 0.15 || colPower[col] < total * 0.15) return 0;
    if (rowPower[row] < secondRow * 4.0 || colPower[col] < secondCol * 4.0) return 0;
    const double ratio = rowPower[row] / colPower[col];
    if (ratio <= 0.0) return 0;
    const double twist = std::fabs(10.0 * std::log10(ratio));
    if (twist > 8.0) return 0;
    return static_cast<unsigned char>(kMap[row][col]);
}

}  // namespace

GoertzelDtmf::GoertzelDtmf(int sampleRate) : sampleRate(sampleRate > 0 ? sampleRate : 8000) {}

int GoertzelDtmf::process(const int16_t* pcm, int count) {
    if (!pcm || count <= 0) return 0;
    pending.insert(pending.end(), pcm, pcm + count);
    int emitted = 0;
    while (static_cast<int>(pending.size()) >= kFrame) {
        const int found = detectFrame(pending.data(), kFrame, sampleRate);
        if (found != 0) {
            if (found == lastDigit) {
                ++repeat;
            } else {
                lastDigit = found;
                repeat = 1;
            }
            gap = 0;
            if (repeat == 2) emitted = found;
        } else {
            ++gap;
            if (gap > 3) {
                lastDigit = 0;
                repeat = 0;
            }
        }
        pending.erase(pending.begin(), pending.begin() + kFrame);
    }
    return emitted;
}
