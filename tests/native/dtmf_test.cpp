#include "dtmf_goertzel.h"
#include <vector>
#include <cmath>
#include <cassert>
#include <iostream>
int main() {
    const double rows[] = {697,770,852,941}, cols[] = {1209,1336,1477,1633};
    const char* digits = "123A456B789C*0#D";
    for (int d=0; d<16; ++d) {
        GoertzelDtmf detector(8000);
        std::vector<int16_t> tone(960), silence(1000);
        for (int i=0;i<960;++i) tone[i] = static_cast<int16_t>(8000 * (sin(2*3.141592653589793*rows[d/4]*i/8000) + sin(2*3.141592653589793*cols[d%4]*i/8000)));
        assert(detector.process(tone.data(), tone.size()) == digits[d]);
        assert(detector.process(tone.data(), tone.size()) == 0);
        assert(detector.process(silence.data(), silence.size()) == 0);
        assert(detector.process(tone.data(), tone.size()) == digits[d]);
    }
    GoertzelDtmf detector(8000);
    std::vector<int16_t> quiet(960, 1);
    assert(detector.process(quiet.data(), quiet.size()) == 0);
    std::cout << "Native DTMF digits, held-key debounce and release tests passed\n";
}
