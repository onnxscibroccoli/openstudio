#pragma once
#include <cstdint>
#include <vector>

class GoertzelDtmf {
public:
    explicit GoertzelDtmf(int sampleRate);
    int process(const int16_t* pcm, int count);

private:
    int sampleRate;
    std::vector<int16_t> pending;
    int lastDigit = 0;
    int repeat = 0;
    int gap = 0;
};
