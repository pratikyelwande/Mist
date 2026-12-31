// Host test. See docs/sound-profiles.md for the build command.
#include "DspProcessor.h"
#include "ParametricEq.h"
#include <algorithm>
#include <array>
#include <cassert>
#include <cmath>
#include <thread>

using namespace lastwave::audio;

int main() {
    constexpr auto count = ParametricEq::kMaxFilters;
    static_assert(count == 38);
    std::array<int, count> type{};
    std::array<float, count> hz, gain{}, q;
    hz.fill(1000.0F);
    q.fill(1.0F);
    gain.back() = 6.0F;
    auto publish = [&](float preamp) {
        ParametricEq::publish(true, preamp, type.data(), hz.data(), gain.data(), q.data(), nullptr, count);
    };
    publish(-6.0F);
    assert(std::abs(ParametricEq::responseDb(48000, 1000)) < 0.001);
    hz.back() = 16000.0F;
    publish(-6.0F);
    assert(std::abs(ParametricEq::responseDb(32000, 1000) + 6.0) < 0.001);
    publish(0.0F);
    assert(std::abs(ParametricEq::responseDb(32000, 1000)) < 0.001);
    hz.back() = 1000.0F;
    publish(-6.0F);
    DspProcessor dsp;
    dsp.configure(48000);
    std::array<float, 2048> samples{};
    samples.fill(0.5F);
    const auto clean = samples;
    dsp.setBitPerfect(true);
    dsp.process(samples.data(), 1024, 2);
    assert(samples == clean);
    dsp.setBitPerfect(false);
    dsp.process(samples.data(), 1024, 2);
    assert(samples != clean);

    // A live preamp edit must fade from the old gain with identical channels.
    gain.fill(0.0F);
    publish(0.0F);
    ParametricEq eq;
    eq.configure(48000, 2);
    publish(-20.0F);
    samples = clean;
    assert(eq.process(samples.data(), 1024, 2));
    assert(samples[0] == 0.5F && std::abs(samples.back() - 0.05F) < 0.0001F);
    for (unsigned i = 2; i < samples.size(); i += 2) {
        assert(samples[i] == samples[i + 1]);
        assert(std::abs(samples[i] - samples[i - 2]) < 0.001F);
    }

    std::thread writer([&] {
        for (int i = 0; i < 10000; ++i) {
            gain.back() = i % 2 ? 20.0F : 0.0F;
            publish(-gain.back());
        }
    });
    for (int i = 0; i < 500; ++i) {
        samples = clean;
        eq.process(samples.data(), 1024, 2);
        for (float value : samples) assert(std::isfinite(value) && std::abs(value) < 1.0F);
    }
    writer.join();
}
