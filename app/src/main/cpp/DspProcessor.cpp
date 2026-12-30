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

#include "DspProcessor.h"

#include <algorithm>
#include <cmath>
#include <mutex>
#include <vector>

namespace lastwave::audio {
namespace {

constexpr double kPi = 3.1415926535897932384626433832795;
constexpr std::int32_t kTrimIntervalFrames = 128;
// -0.5 dBFS ceiling protects against true-peak clipping while maintaining high dynamic impact.
constexpr float kOutputCeiling = 0.944060876F;
// -1.5 dBFS soft-knee threshold: perfectly linear below this.
constexpr float kSoftKneeThreshold = 0.841395141F;
constexpr float kClarityMakeupGain = 1.04F;
constexpr float kClarityStereoWidth = 1.22F;
constexpr float kAirExciterAmount = 0.18F;
// Studio Master Clarity design gains (dB). Single source for configure()
// and trim rebuilds; per-stage trims add to these values.
constexpr double kClarityBassGainDb = 3.2;
constexpr double kClarityLowMidGainDb = -3.0;
constexpr double kClarityBoxinessGainDb = -1.4;
constexpr double kClarityPresenceGainDb = 3.8;
constexpr double kClarityAirGainDb = 4.8;
constexpr float kClarityTrimMinDb = -12.0F;
constexpr float kClarityTrimMaxDb = 12.0F;
// Native preset trim vectors in header-documented stage order 0..7.
// Mirrored as data in ClarityPresets.kt; REFERENCE is all zeros.
constexpr std::array<float, DspProcessor::kClarityTrimCount> kClarityPresetReferenceTrims{
    0.0F, 0.0F, 0.0F, 0.0F, 0.0F, 0.0F, 0.0F, 0.0F};
// SPEAKER: reduced sub-bass lift for small drivers, slightly gentler air.
constexpr std::array<float, DspProcessor::kClarityTrimCount> kClarityPresetSpeakerTrims{
    0.0F, -1.5F, 0.0F, 0.0F, 0.0F, -0.5F, 0.0F, 0.0F};
// HEADPHONE: close-coupled drivers exaggerate bass and presence.
constexpr std::array<float, DspProcessor::kClarityTrimCount> kClarityPresetHeadphoneTrims{
    0.0F, -0.5F, 0.0F, 0.0F, -1.0F, 0.0F, 0.0F, 0.0F};
// DAC: revealing downstream chain, gentler top octave.
constexpr std::array<float, DspProcessor::kClarityTrimCount> kClarityPresetDacTrims{
    0.0F, 0.0F, 0.0F, 0.0F, 0.0F, -1.5F, 0.0F, -1.0F};

double safeFrequency(double sampleRate, double frequency) noexcept {
    return std::clamp(frequency, 1.0, sampleRate * 0.45);
}

float sanitizedClarityTrim(float trimDb) noexcept {
    if (!std::isfinite(trimDb)) return 0.0F;
    return std::clamp(trimDb, kClarityTrimMinDb, kClarityTrimMaxDb);
}

float clarityTrimLinearGain(float trimDb) noexcept {
    // Exact unity for the neutral default, so untouched stages stay
    // bit-identical without needing a bypass branch in the audio loop.
    if (trimDb == 0.0F) return 1.0F;
    return std::pow(10.0F, trimDb / 20.0F);
}

// Live-instance registry backing the JNI broadcast helpers. Control thread
// only (construction, destruction, JNI setters); the audio thread never
// touches it.
std::mutex& clarityRegistryMutex() {
    static std::mutex mutex;
    return mutex;
}

std::vector<DspProcessor*>& clarityRegistry() {
    static std::vector<DspProcessor*> instances;
    return instances;
}

}  // namespace

DspProcessor::DspProcessor() noexcept {
    for (auto& trim : targetClarityTrimsDb_) trim.store(0.0F, std::memory_order_relaxed);
    std::lock_guard<std::mutex> registryLock(clarityRegistryMutex());
    clarityRegistry().push_back(this);
}

DspProcessor::~DspProcessor() {
    std::lock_guard<std::mutex> registryLock(clarityRegistryMutex());
    auto& instances = clarityRegistry();
    instances.erase(
        std::remove(instances.begin(), instances.end(), this),
        instances.end());
}

void DspProcessor::configure(double sampleRate) noexcept {
    sampleRate_ = std::max(sampleRate, 8000.0);
    // Snap clarity parameterization set before the stream opened. Neutral
    // trims add exactly 0.0 to the design gains below, so the default
    // coefficients are unchanged from the previous fixed chain.
    currentClarityWet_ = std::clamp(
        targetClarityWet_.load(std::memory_order_acquire), 0.0F, 1.0F);
    for (std::size_t stage = 0; stage < kClarityTrimCount; ++stage) {
        const float trim = sanitizedClarityTrim(
            targetClarityTrimsDb_[stage].load(std::memory_order_acquire));
        currentClarityTrimsDb_[stage] = trim;
        appliedClarityTrimsDb_[stage] = trim;
        clarityTrimLinear_[stage] = clarityTrimLinearGain(trim);
    }
    clarityExciterAmount_ = kAirExciterAmount * clarityTrimLinear_[7];
    // Studio Master Clarity Acoustic Contouring:
    // 1. Subsonic highpass: tight 24 Hz cutoff removes rumble and saves amp headroom
    subBassHighPass_ = Biquad::highPass(sampleRate_, 24.0, 0.7071067811865476);
    // 2. Bass foundation: punchy 72 Hz body with controlled bandwidth
    bassFoundation_ = Biquad::peaking(
        sampleRate_, 72.0, 0.80,
        kClarityBassGainDb + static_cast<double>(currentClarityTrimsDb_[1]));
    // 3. Low-mid anti-mud: surgical 280 Hz dip removes boxiness and unmasks vocals
    lowMidSeparation_ = Biquad::peaking(
        sampleRate_, 280.0, 0.90,
        kClarityLowMidGainDb + static_cast<double>(currentClarityTrimsDb_[2]));
    // 4. Boxiness & resonance control: smooth 750 Hz control
    boxinessControl_ = Biquad::peaking(
        sampleRate_, 750.0, 0.85,
        kClarityBoxinessGainDb + static_cast<double>(currentClarityTrimsDb_[3]));
    // 5. Vocal presence & instrument detail: articulate 3400 Hz lift
    presenceDetail_ = Biquad::peaking(
        sampleRate_, 3400.0, 0.85,
        kClarityPresenceGainDb + static_cast<double>(currentClarityTrimsDb_[4]));
    // 6. Silky air shelf: pristine 10.5 kHz high-frequency extension
    airDetail_ = Biquad::highShelf(
        sampleRate_, 10500.0, 0.85,
        kClarityAirGainDb + static_cast<double>(currentClarityTrimsDb_[5]));
    // 7. Mono-Bass filter: 130 Hz highpass for Side channel (locks low-end to center, zero blur)
    monoBassFilter_ = Biquad::highPass(sampleRate_, 130.0, 0.7071067811865476);
    // 8. Harmonic air exciter: 6000 Hz highpass to isolate highs for tape-style harmonic sheen
    airExciterFilter_ = Biquad::highPass(sampleRate_, 6000.0, 0.7071067811865476);
    crossfeed_.configure(sampleRate_, 700.0, 4.5);
    rampPerFrame_ = static_cast<float>(1.0 / (sampleRate_ * 0.050));
    trimSmoothing_ = static_cast<float>(1.0 - std::exp(
        -static_cast<double>(kTrimIntervalFrames) / (sampleRate_ * 0.010)));
    limiterRelease_ = static_cast<float>(
        1.0 - std::exp(-1.0 / (sampleRate_ * 0.150)));
    dcBlockerR_ = static_cast<float>(
        std::exp(-2.0 * kPi * 10.0 / sampleRate_));
    microFadeFrameCount_ = std::max(
        1,
        static_cast<std::int32_t>(std::llround(sampleRate_ * 0.002)));
    currentWet_ = targetEnabled_.load(std::memory_order_acquire) ? 1.0F : 0.0F;
    trimUpdateCountdown_ = 0;
    limiterGain_ = 1.0F;
    clarityChainActive_ = currentWet_ > 0.0F;
    parametricEq_.configure(sampleRate_, 2);
    reset();
}

void DspProcessor::reset() noexcept {
    subBassHighPass_.clear();
    bassFoundation_.clear();
    lowMidSeparation_.clear();
    boxinessControl_.clear();
    presenceDetail_.clear();
    airDetail_.clear();
    monoBassFilter_.clear();
    airExciterFilter_.clear();
    crossfeed_.clear();
    parametricEq_.reset();
    limiterGain_ = 1.0F;
    microFadePosition_ = 0;
    dcXPrev_.fill(0.0);
    dcYPrev_.fill(0.0);
}

void DspProcessor::setStudioMasterClarity(bool enabled) noexcept {
    targetEnabled_.store(enabled, std::memory_order_release);
}

void DspProcessor::setBitPerfect(bool enabled) noexcept {
    bitPerfectEnabled_.store(enabled, std::memory_order_release);
}

void DspProcessor::setPeakProtectionEnabled(bool enabled) noexcept {
    peakProtectionEnabled_.store(enabled, std::memory_order_release);
}

void DspProcessor::setClarityWet(float wet) noexcept {
    if (!std::isfinite(wet)) wet = 1.0F;
    targetClarityWet_.store(std::clamp(wet, 0.0F, 1.0F), std::memory_order_release);
}

void DspProcessor::setClarityTrims(const float* trimsDb, std::size_t trimCount) noexcept {
    if (trimsDb != nullptr && trimCount == kClarityTrimCount) {
        for (std::size_t stage = 0; stage < kClarityTrimCount; ++stage) {
            targetClarityTrimsDb_[stage].store(
                sanitizedClarityTrim(trimsDb[stage]),
                std::memory_order_release);
        }
    }
}

void DspProcessor::setClarityPreset(int preset) noexcept {
    const float* trims = nullptr;
    switch (preset) {
        case kClarityPresetReference:
            trims = kClarityPresetReferenceTrims.data();
            break;
        case kClarityPresetSpeaker:
            trims = kClarityPresetSpeakerTrims.data();
            break;
        case kClarityPresetHeadphone:
            trims = kClarityPresetHeadphoneTrims.data();
            break;
        case kClarityPresetDac:
            trims = kClarityPresetDacTrims.data();
            break;
        default:
            return;
    }
    setClarityTrims(trims, kClarityTrimCount);
}

void DspProcessor::setClarityAtmosBypass(bool bypass) noexcept {
    atmosBypassEnabled_.store(bypass, std::memory_order_release);
}

void DspProcessor::broadcastClarityWet(float wet) {
    std::lock_guard<std::mutex> registryLock(clarityRegistryMutex());
    for (auto* instance : clarityRegistry()) {
        if (instance != nullptr) instance->setClarityWet(wet);
    }
}

void DspProcessor::broadcastClarityTrims(const float* trimsDb, std::size_t trimCount) {
    std::lock_guard<std::mutex> registryLock(clarityRegistryMutex());
    for (auto* instance : clarityRegistry()) {
        if (instance != nullptr) instance->setClarityTrims(trimsDb, trimCount);
    }
}

void DspProcessor::broadcastClarityPreset(int preset) {
    std::lock_guard<std::mutex> registryLock(clarityRegistryMutex());
    for (auto* instance : clarityRegistry()) {
        if (instance != nullptr) instance->setClarityPreset(preset);
    }
}

void DspProcessor::broadcastClarityAtmosBypass(bool bypass) {
    std::lock_guard<std::mutex> registryLock(clarityRegistryMutex());
    for (auto* instance : clarityRegistry()) {
        if (instance != nullptr) instance->setClarityAtmosBypass(bypass);
    }
}

void DspProcessor::applyClarityTrim(std::size_t stage, float trimDb) noexcept {
    const double trim = static_cast<double>(trimDb);
    switch (stage) {
        case 1:
            bassFoundation_.setPeaking(
                sampleRate_, 72.0, 0.80, kClarityBassGainDb + trim);
            break;
        case 2:
            lowMidSeparation_.setPeaking(
                sampleRate_, 280.0, 0.90, kClarityLowMidGainDb + trim);
            break;
        case 3:
            boxinessControl_.setPeaking(
                sampleRate_, 750.0, 0.85, kClarityBoxinessGainDb + trim);
            break;
        case 4:
            presenceDetail_.setPeaking(
                sampleRate_, 3400.0, 0.85, kClarityPresenceGainDb + trim);
            break;
        case 5:
            airDetail_.setHighShelf(
                sampleRate_, 10500.0, 0.85, kClarityAirGainDb + trim);
            break;
        case 0:
        case 6:
        case 7:
            clarityTrimLinear_[stage] = clarityTrimLinearGain(trimDb);
            clarityExciterAmount_ = kAirExciterAmount * clarityTrimLinear_[7];
            break;
        default:
            break;
    }
}

void DspProcessor::process(
    float* samples,
    std::int32_t frameCount,
    std::int32_t channelCount) noexcept {
    if (samples == nullptr || frameCount <= 0 || (channelCount != 1 && channelCount != 2)) return;
    if (bitPerfectEnabled_.load(std::memory_order_acquire)) return;
    const bool profileActive = parametricEq_.process(samples, frameCount, channelCount);
    // Atmos-aware bypass forces the clarity chain off independent of the
    // on/off toggle, keeping multichannel/spatial content untouched while
    // preserving the toggle state for stereo afterwards.
    const bool atmosBypassed = atmosBypassEnabled_.load(std::memory_order_acquire);
    const float target = (targetEnabled_.load(std::memory_order_acquire) && !atmosBypassed)
        ? 1.0F
        : 0.0F;
    const bool peakProtectionEnabled = peakProtectionEnabled_.load(std::memory_order_acquire);
    if (target > 0.0F) clarityChainActive_ = true;
    const bool active = profileActive || target > 0.0F || currentWet_ > 0.0F ||
        std::abs(limiterGain_ - 1.0F) >= 0.00001F;
    if (!active) return;
    const bool protectionRequired = peakProtectionEnabled;

    // Once per block: an acquire load per frame is a barrier on ARM.
    const float targetClarityMix = targetClarityWet_.load(std::memory_order_acquire);
    for (std::int32_t frame = 0; frame < frameCount; ++frame) {
        if (currentWet_ < target) {
            currentWet_ = std::min(target, currentWet_ + rampPerFrame_);
        } else if (currentWet_ > target) {
            currentWet_ = std::max(target, currentWet_ - rampPerFrame_);
        }
        // Clarity wet/dry mix follows the same 50 ms ramp so mix and preset
        // moves never click. At the default 1.0 the factor stays exactly
        // 1.0, keeping the output bit-identical.
        if (currentClarityWet_ < targetClarityMix) {
            currentClarityWet_ = std::min(targetClarityMix, currentClarityWet_ + rampPerFrame_);
        } else if (currentClarityWet_ > targetClarityMix) {
            currentClarityWet_ = std::max(targetClarityMix, currentClarityWet_ - rampPerFrame_);
        }

        if (trimUpdateCountdown_-- <= 0) {
            for (std::size_t stage = 0; stage < kClarityTrimCount; ++stage) {
                const float trimTarget =
                    targetClarityTrimsDb_[stage].load(std::memory_order_acquire);
                float& trimCurrent = currentClarityTrimsDb_[stage];
                trimCurrent += (trimTarget - trimCurrent) * trimSmoothing_;
                if (std::abs(trimTarget - trimCurrent) < 0.0005F) {
                    trimCurrent = trimTarget;
                }
                if (trimCurrent != appliedClarityTrimsDb_[stage]) {
                    appliedClarityTrimsDb_[stage] = trimCurrent;
                    applyClarityTrim(stage, trimCurrent);
                }
            }
            trimUpdateCountdown_ = kTrimIntervalFrames - 1;
        }

        const std::size_t offset = static_cast<std::size_t>(frame) *
            static_cast<std::size_t>(channelCount);
        // One-pole DC blocker ahead of all gain staging: a stream DC offset
        // asymmetrically consumes peak headroom and clicks at boundaries.
        const double dcInputLeft = samples[offset];
        const double dcOutputLeft =
            dcInputLeft - dcXPrev_[0] + dcBlockerR_ * dcYPrev_[0];
        dcXPrev_[0] = dcInputLeft;
        dcYPrev_[0] = dcOutputLeft;
        float dryLeft = static_cast<float>(dcOutputLeft);
        float dryRight;
        if (channelCount == 2) {
            const double dcInputRight = samples[offset + 1U];
            const double dcOutputRight =
                dcInputRight - dcXPrev_[1] + dcBlockerR_ * dcYPrev_[1];
            dcXPrev_[1] = dcInputRight;
            dcYPrev_[1] = dcOutputRight;
            dryRight = static_cast<float>(dcOutputRight);
        } else {
            dryRight = dryLeft;
        }
        float outputLeft = dryLeft;
        float outputRight = dryRight;
        if (clarityChainActive_) {
            // Effective wet amount: enable crossfade times the clarity mix.
            // At the default mix of 1.0 this equals currentWet_ exactly.
            const float clarityMix = currentWet_ * currentClarityWet_;
            float wetLeft = subBassHighPass_.tick(dryLeft, 0) * clarityTrimLinear_[0];
            float wetRight = channelCount == 2
                ? subBassHighPass_.tick(dryRight, 1) * clarityTrimLinear_[0]
                : wetLeft;
            wetLeft = bassFoundation_.tick(wetLeft, 0);
            wetRight = channelCount == 2
                ? bassFoundation_.tick(wetRight, 1)
                : wetLeft;
            wetLeft = lowMidSeparation_.tick(wetLeft, 0);
            wetRight = channelCount == 2
                ? lowMidSeparation_.tick(wetRight, 1)
                : wetLeft;
            wetLeft = boxinessControl_.tick(wetLeft, 0);
            wetRight = channelCount == 2
                ? boxinessControl_.tick(wetRight, 1)
                : wetLeft;
            wetLeft = presenceDetail_.tick(wetLeft, 0);
            wetRight = channelCount == 2
                ? presenceDetail_.tick(wetRight, 1)
                : wetLeft;
            wetLeft = airDetail_.tick(wetLeft, 0);
            wetRight = channelCount == 2
                ? airDetail_.tick(wetRight, 1)
                : wetLeft;

            // Harmonic Air Exciter: extracts highs above 6 kHz and generates silky tape-style sheen
            const float exciterInLeft = airExciterFilter_.tick(dryLeft, 0);
            const float exciterInRight = channelCount == 2
                ? airExciterFilter_.tick(dryRight, 1)
                : exciterInLeft;
            const float excitedLeft = exciterInLeft - (exciterInLeft * exciterInLeft * exciterInLeft * 0.25F);
            const float excitedRight = exciterInRight - (exciterInRight * exciterInRight * exciterInRight * 0.25F);
            wetLeft += excitedLeft * clarityExciterAmount_;
            wetRight += excitedRight * clarityExciterAmount_;

            if (channelCount == 2) {
                const float mid = (wetLeft + wetRight) * 0.5F;
                const float rawSide = (wetLeft - wetRight) * 0.5F;
                // Mono-Bass (Anti-Blur): pass side through 130 Hz highpass so bass stays centered mono
                const float sideHigh = monoBassFilter_.tick(rawSide, 0) * clarityTrimLinear_[6];
                const float wideSide = sideHigh * kClarityStereoWidth;
                wetLeft = mid + wideSide;
                wetRight = mid - wideSide;
            }
            wetLeft *= kClarityMakeupGain;
            wetRight *= kClarityMakeupGain;
            // Headphone crossfeed is intentionally not applied globally: on
            // phone speakers and some OEM spatializers it can create phasey,
            // device-dependent coloration that listeners report as distortion.
            outputLeft += (wetLeft - dryLeft) * clarityMix;
            outputRight += (wetRight - dryRight) * clarityMix;
        }

        // Analog soft-knee saturation: provides clean headroom without squashing the track
        auto softSaturate = [](float x) noexcept -> float {
            const float absX = std::abs(x);
            if (absX <= kSoftKneeThreshold) return x;
            constexpr float range = kOutputCeiling - kSoftKneeThreshold;
            const float excess = absX - kSoftKneeThreshold;
            const float ratio = std::tanh(excess / range);
            const float saturated = kSoftKneeThreshold + range * ratio;
            return x >= 0.0F ? saturated : -saturated;
        };

        const float peak = std::max(std::abs(outputLeft), std::abs(outputRight));
        // Envelope limiter for extreme overloads (> 1.25 peak), preserving dynamic punch
        constexpr float kLimiterEngageThreshold = 1.25F;
        const float requiredLimiterGain = protectionRequired && peak > kLimiterEngageThreshold
            ? kLimiterEngageThreshold / peak
            : 1.0F;
        if (requiredLimiterGain < limiterGain_) {
            limiterGain_ = requiredLimiterGain;
        } else {
            limiterGain_ += (1.0F - limiterGain_) * limiterRelease_;
            if (1.0F - limiterGain_ < 0.00001F) limiterGain_ = 1.0F;
        }
        float finalGain = limiterGain_;
        if (microFadePosition_ < microFadeFrameCount_) {
            const double phase = kPi * static_cast<double>(microFadePosition_ + 1) /
                static_cast<double>(microFadeFrameCount_);
            finalGain *= static_cast<float>(0.5 * (1.0 - std::cos(phase)));
            ++microFadePosition_;
        }
        outputLeft *= finalGain;
        outputRight *= finalGain;
        if (protectionRequired) {
            outputLeft = softSaturate(outputLeft);
            outputRight = softSaturate(outputRight);
        }
        outputLeft = std::isfinite(outputLeft)
            ? std::clamp(outputLeft, -kOutputCeiling, kOutputCeiling)
            : 0.0F;
        outputRight = std::isfinite(outputRight)
            ? std::clamp(outputRight, -kOutputCeiling, kOutputCeiling)
            : 0.0F;
        samples[offset] = outputLeft;
        if (channelCount == 2) samples[offset + 1U] = outputRight;
    }
    for (Biquad* filter : {&subBassHighPass_, &bassFoundation_, &lowMidSeparation_, &boxinessControl_,
             &presenceDetail_, &airDetail_, &monoBassFilter_, &airExciterFilter_}) {
        filter->settle();
    }

    if (target == 0.0F && currentWet_ == 0.0F && clarityChainActive_) {
        // Once bypass has fully crossfaded, stop burning CPU on a result that
        // is multiplied by zero. The next enable starts from clean state.
        subBassHighPass_.clear();
        bassFoundation_.clear();
        lowMidSeparation_.clear();
        boxinessControl_.clear();
        presenceDetail_.clear();
        airDetail_.clear();
        crossfeed_.clear();
        clarityChainActive_ = false;
    }
}

DspProcessor::Biquad DspProcessor::Biquad::highPass(
    double sampleRate,
    double frequency,
    double q) noexcept {
    Biquad filter;
    const double omega = 2.0 * kPi * safeFrequency(sampleRate, frequency) / sampleRate;
    const double cosine = std::cos(omega);
    const double alpha = std::sin(omega) / (2.0 * std::max(q, 0.01));
    const double a0 = 1.0 + alpha;
    filter.b0 = ((1.0 + cosine) * 0.5) / a0;
    filter.b1 = -(1.0 + cosine) / a0;
    filter.b2 = filter.b0;
    filter.a1 = (-2.0 * cosine) / a0;
    filter.a2 = (1.0 - alpha) / a0;
    return filter;
}

DspProcessor::Biquad DspProcessor::Biquad::peaking(
    double sampleRate,
    double frequency,
    double q,
    double gainDb) noexcept {
    Biquad filter;
    const double omega = 2.0 * kPi * safeFrequency(sampleRate, frequency) / sampleRate;
    const double cosine = std::cos(omega);
    const double alpha = std::sin(omega) / (2.0 * std::max(q, 0.01));
    const double amplitude = std::pow(10.0, gainDb / 40.0);
    const double a0 = 1.0 + alpha / amplitude;
    filter.b0 = (1.0 + alpha * amplitude) / a0;
    filter.b1 = (-2.0 * cosine) / a0;
    filter.b2 = (1.0 - alpha * amplitude) / a0;
    filter.a1 = filter.b1;
    filter.a2 = (1.0 - alpha / amplitude) / a0;
    return filter;
}

DspProcessor::Biquad DspProcessor::Biquad::highShelf(
    double sampleRate,
    double frequency,
    double slope,
    double gainDb) noexcept {
    Biquad filter;
    const double omega = 2.0 * kPi * safeFrequency(sampleRate, frequency) / sampleRate;
    const double cosine = std::cos(omega);
    const double sine = std::sin(omega);
    const double amplitude = std::pow(10.0, gainDb / 40.0);
    const double safeSlope = std::clamp(slope, 0.1, 1.0);
    const double alpha = (sine * 0.5) * std::sqrt(
        (amplitude + 1.0 / amplitude) * (1.0 / safeSlope - 1.0) + 2.0);
    const double beta = 2.0 * std::sqrt(amplitude) * alpha;
    const double a0 =
        (amplitude + 1.0) - (amplitude - 1.0) * cosine + beta;
    filter.b0 = amplitude *
        ((amplitude + 1.0) + (amplitude - 1.0) * cosine + beta) / a0;
    filter.b1 = -2.0 * amplitude *
        ((amplitude - 1.0) + (amplitude + 1.0) * cosine) / a0;
    filter.b2 = amplitude *
        ((amplitude + 1.0) + (amplitude - 1.0) * cosine - beta) / a0;
    filter.a1 = 2.0 *
        ((amplitude - 1.0) - (amplitude + 1.0) * cosine) / a0;
    filter.a2 =
        ((amplitude + 1.0) - (amplitude - 1.0) * cosine - beta) / a0;
    return filter;
}

void DspProcessor::Biquad::setPeaking(
    double sampleRate,
    double frequency,
    double q,
    double gainDb) noexcept {
    const Biquad coefficients = peaking(sampleRate, frequency, q, gainDb);
    b0 = coefficients.b0;
    b1 = coefficients.b1;
    b2 = coefficients.b2;
    a1 = coefficients.a1;
    a2 = coefficients.a2;
}

void DspProcessor::Biquad::setHighShelf(
    double sampleRate,
    double frequency,
    double slope,
    double gainDb) noexcept {
    const Biquad coefficients = highShelf(sampleRate, frequency, slope, gainDb);
    b0 = coefficients.b0;
    b1 = coefficients.b1;
    b2 = coefficients.b2;
    a1 = coefficients.a1;
    a2 = coefficients.a2;
}

void DspProcessor::Crossfeed::configure(
    double sampleRate,
    double cutoffHz,
    double levelDb) noexcept {
    // Reference BS2B topology: complementary single-pole low-pass crossfeed
    // and high-boost direct path. 700 Hz / 4.5 dB is Bauer's default profile.
    const double frequencyLow = safeFrequency(sampleRate, cutoffHz);
    const double feedLevel = std::abs(levelDb);
    const double gainDbLow = feedLevel * (-5.0 / 6.0) - 3.0;
    const double gainDbHigh = feedLevel / 6.0 - 3.0;
    const double gainLow = std::pow(10.0, gainDbLow / 20.0);
    const double gainHigh = 1.0 - std::pow(10.0, gainDbHigh / 20.0);
    const double frequencyHigh = frequencyLow * std::pow(
        2.0,
        (gainDbLow - 20.0 * std::log10(gainHigh)) / 12.0);

    const double xLow = std::exp(-2.0 * kPi * frequencyLow / sampleRate);
    b1Low = xLow;
    a0Low = gainLow * (1.0 - xLow);

    const double xHigh = std::exp(
        -2.0 * kPi * safeFrequency(sampleRate, frequencyHigh) / sampleRate);
    b1High = xHigh;
    a0High = 1.0 - gainHigh * (1.0 - xHigh);
    a1High = -xHigh;
    gain = 1.0 / (1.0 - gainHigh + gainLow);
    clear();
}

}  // namespace lastwave::audio
