/*
 * Copyright (C) 2026 LastWave Authors (https://github.com/Clash-Projects/LastWave-Native)
 *
 * SPDX-License-Identifier: GPL-3.0-only
 *
 * This file is part of LastWave.
 *
 * LastWave is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, version 3 of the License.
 *
 * LastWave is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with LastWave. If not, see <https://www.gnu.org/licenses/>.
 */

#pragma once

#include <array>
#include <atomic>
#include <cstddef>
#include <cstdint>

namespace lastwave::audio {

/**
 * Parametric equalizer (AutoEQ / manual PEQ).
 *
 * One process-wide configuration is published from the control thread
 * ([publish]) and picked up lock-free by every instance on its next block:
 * the native DSP chain and internal direct PCM. Bit-perfect and exclusive
 * USB output bypass the profile.
 */
class ParametricEq final {
public:
    static constexpr std::size_t kMaxFilters = 20 + 15 + 3; // manual filters, ISO bands, tone controls
    static constexpr std::size_t kMaxChannels = 2;

    enum FilterType : std::int32_t {
        kPeaking = 0,
        kLowShelf = 1,
        kHighShelf = 2,
        kLowPass = 3,
        kHighPass = 4,
    };

    // PCM encodings accepted by processPcm (same values as Kotlin's
    // NativePcmEncoding: 16-bit, packed 24-bit, 32-bit int, float).
    static constexpr std::int32_t kPcm16 = 0;
    static constexpr std::int32_t kPcm24Packed = 1;
    static constexpr std::int32_t kPcm32 = 2;
    static constexpr std::int32_t kPcmFloat = 3;

    /** Control thread. Arrays hold [count] entries; count is clamped to kMaxFilters. */
    static void publish(
        bool enabled,
        float preampDb,
        const std::int32_t* types,
        const float* frequenciesHz,
        const float* gainsDb,
        const float* qs,
        const std::uint8_t* filterEnabled,
        std::size_t count) noexcept;

    /** True when a published, enabled configuration has at least one active filter or a preamp. */
    static bool isEngaged() noexcept;

    void configure(double sampleRate, std::int32_t channels) noexcept;
    void reset() noexcept;

    /**
     * Float interleaved, in place. Returns true when the EQ was applied
     * (false = disabled, nothing touched).
     */
    bool process(float* interleaved, std::int32_t frameCount, std::int32_t channelCount) noexcept;

    /**
     * Integer / float PCM in its own packing, in place (direct routes).
     * 16-bit output gets TPDF dither. Returns true when applied.
     */
    bool processPcm(std::uint8_t* data, std::size_t byteCount, std::int32_t encoding) noexcept;

    /** Magnitude in dB of the published configuration at [frequency] (preamp included). */
    static double responseDb(double sampleRate, double frequency) noexcept;

private:
    struct Coefficients final {
        double b0{1.0};
        double b1{0.0};
        double b2{0.0};
        double a1{0.0};
        double a2{0.0};
    };

    struct Spec final {
        std::int32_t type{kPeaking};
        double frequency{1000.0};
        double gainDb{0.0};
        double q{0.707};
    };

    static Coefficients design(const Spec& spec, double sampleRate) noexcept;
    static double magnitude(const Coefficients& c, double sampleRate, double frequency) noexcept;
    void syncConfiguration() noexcept;

    struct Cascade {
        double gain{1.0};
        std::size_t count{0};
        std::array<Coefficients, kMaxFilters> coefficients{};
        std::array<std::array<double, kMaxChannels>, kMaxFilters> z1{};
        std::array<std::array<double, kMaxChannels>, kMaxFilters> z2{};

        double tick(double value, std::size_t channel) noexcept {
            for (std::size_t i = 0; i < count; ++i) {
                const auto& c = coefficients[i];
                const double out = c.b0 * value + z1[i][channel];
                z1[i][channel] = c.b1 * value - c.a1 * out + z2[i][channel];
                z2[i][channel] = c.b2 * value - c.a2 * out;
                value = out;
            }
            return value * gain;
        }
    };

    inline float tick(float input, std::size_t channel) noexcept {
        double value = current_.tick(input, channel);
        if (fade_ > 0) {
            const double old = previous_.tick(input, channel);
            value += (old - value) * fade_ / fadeFrames_;
        }
        return static_cast<float>(value);
    }

    double sampleRate_{48000.0};
    std::int32_t channels_{2};
    std::uint32_t appliedRevision_{0xFFFFFFFFU};
    double appliedSampleRate_{0.0};
    Cascade current_{};
    Cascade previous_{};
    int fade_{0};
    int fadeFrames_{1};
    bool active_{false};
    std::uint32_t ditherState_{0x12345678U};
};

}  // namespace lastwave::audio
