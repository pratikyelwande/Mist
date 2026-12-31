# Audio Studio (Sound Profiles)

## Set up a device

1. Open **Settings → Audio → Audio Studio**. Check the output card while audio is playing. **Output details** shows the source and the PCM format Mist can verify. An idle prediction is labelled **Expected output**.
2. Pick one of the **17 built-in measured AutoEQ quick profiles** (offline-ready across **AirPods**, **Buds**, **IEM**, and **Headphones** — e.g. AirPods Pro 2 ANC, AirPods 3, AirPods Max, Apple EarPods, Sony WF-1000XM5, Galaxy Buds2 Pro, Pixel Buds Pro 2, Nothing ear (a), OnePlus Buds Pro 2, Moondrop Chu 2, Truthear Hexa, Truthear Zero RED, KZ ZSN Pro X, TANGZU Wan'er 2, Sony WH-1000XM5, Sennheiser HD 600, Audio-Technica ATH-M50x), or tap **Search all** for 8,800+ models.
3. Expand **My profiles** to manage saved presets, tap **New** to start flat, or duplicate an existing profile from its menu. Give it a name such as *Commute* or *Night*. Edits save automatically, and cards show device assignments, defaults and each EQ curve.
4. Choose **Set as default for …** from the profile menu. Other presets stay available. **Default for other outputs** chooses the fallback for unknown or unassigned routes. **Unassign** keeps the tuning.
5. Tap a card for a temporary override. **Reset override** returns to the automatic selection. A change of route also clears the override. Turn **Automatic profiles** off to use the fallback and manual choices only.

A model search never substitutes another generation. If the exact model, eartips or ANC configuration is missing, use manual EQ. The [AutoEQ catalogue](https://github.com/jaakkopasanen/AutoEq/tree/master/results) is fetched from GitHub on demand. Saved filters work offline. The index, downloaded lab profiles and available CSV measurements are cached locally. Rig information can be absent.

## Tune and compare

**Simple** offers Balanced, Deep Bass, Vocal, Warm, Bright, Acoustic and automatic Custom detection, plus bass, midrange (1800 Hz peaking) and treble sliders. Balanced clears the tone adjustments while keeping the selected correction. Normalization and the app volume limit belong to the current profile. The cap adjusts Mist's playback gain gradually. It cannot guarantee a listening level in dB SPL or change Android's system volume.

**Advanced** opens the existing 15-band graphic editor and up to 20 parametric filters. Choose peaking, low shelf, high shelf, low pass or high pass. Select a target for the measured form factor and adjust bass or tilt to refit the lab correction. **Restore lab correction** resets the refit. Choosing a measurement switches graphic EQ off. To combine them, explicitly enable both.

The logarithmic plot shows an animated calculated EQ gain curve (snapping immediately when Android reduced motion is enabled) with accessibility range descriptions. Raw data comes from the lab CSV when available. Corrected response is a prediction based on that measurement. Fit, seal and device firmware can affect what you hear. Curves exclude the uniform preamp attenuation.

**A** plays the tuning from when you opened the profile and **B** plays the edit. Mist compares estimated mean power with equal energy per octave and attenuates the louder side. Both sides use the lower volume cap with normalization suspended. Matching is approximate and depends on the recording. Choose **Off** to resume normal processing. **Undo** reverts the previous edit. **Restore original** restores the opening tuning.

## Routing and processing limits

- Mist listens for [device changes](https://developer.android.com/reference/android/media/AudioDeviceCallback) and [routing changes](https://developer.android.com/reference/android/media/AudioRouting) on the active player deck. After 180 ms it reads the playing track's routed device, or all routed devices on Android 16 and later. While idle, Android 13 and later can provide an [expected media route](https://developer.android.com/reference/android/media/AudioManager#getAudioDevicesForAttributes(android.media.AudioAttributes)). Connecting a device alone never starts playback.
- If Android reports multiple destinations or indistinguishable devices, select a card manually. Bluetooth uses a local digest of an available address, with a unique name as a fallback. Android can hide addresses. Wired devices share the jack (`TYPE_WIRED_HEADPHONES`, `TYPE_WIRED_HEADSET`, `TYPE_LINE_ANALOG`, `TYPE_LINE_DIGITAL`, `TYPE_AUX_LINE`), and identical names can require manual selection. Car mode (`UiModeManager.UI_MODE_TYPE_CAR`) is used only as a display label hint without changing the saved hardware key. The routing observer leaves the player, queue, history, audio focus and unplug handling alone.
- App output is the audio format presented to the Android track or reported by the direct path. The downstream mixer, Bluetooth codec, headset battery and DAC conversion can be unknown. Use the Bluetooth settings shortcut for any ANC or transparency options provided by the system or manufacturer.
- The native stage combines graphic, parametric and tone filters in one cascade. It crossfades changes over 20 ms. Automatic headroom accounts for overlapping boosts and constrains manual preamp. Filters at or above 49% of the sample rate are skipped. The editor assumes 48 kHz until a rate is available. Mist bypasses EQ if more than 40 dB of attenuation would be needed.
- Exclusive USB, bit-perfect playback, system effects and casting suspend incompatible local processing. The platform [audio effect](https://developer.android.com/reference/android/media/audiofx/AudioEffect) fallback supports graphic EQ and available ReplayGain tags. Shared Jam playback suspends profile normalization and volume limits. This branch has no separate Speaker Mode implementation.

## Storage and sharing

The existing `autoeq_prefs` DataStore stores a version 1 library in `device_profiles`. Migration reads the previous correction, saved assignments, automatic switch, graphic presets and loudness settings. The old editors use the same active profile. The fallback ID, per-device defaults and named profiles persist across restarts. Session overrides and A/B selections are temporary.

**Export JSON** saves one versioned profile through Android's file picker. Device assignments and local IDs are cleared, and address-shaped strings are redacted. Check custom names before sharing. **Share PEQ text** includes only the parametric filters and their preamp. Import accepts Mist JSON or AutoEQ parametric text, creates a new unassigned profile and checks the schema, gains, filter count, Q, frequency range and headroom. Input is limited to 65,536 characters.

## Verification

Run the Android checks and the standalone native regression test from the repository root.

```sh
./gradlew :app:testDebugUnitTest :app:lintDebug :app:assembleDebug
g++ -std=c++20 -O2 -pthread -Iapp/src/main/cpp app/src/test/cpp/SoundProfileTest.cpp \
  app/src/main/cpp/DspProcessor.cpp app/src/main/cpp/ParametricEq.cpp -o /tmp/mist-sound-test
/tmp/mist-sound-test
```

For hardware validation, start at low volume with a known local file and a queue of at least two tracks.

| Check | Expected result |
| --- | --- |
| Switch between phone speaker, wired IEM and Bluetooth while playing and paused | Correct default or clear manual prompt. No auto-start, system volume increase, queue reset, history insertion or forced resume after unplugging. |
| Connect a second headset, switch outputs repeatedly, then deny Bluetooth access | No selection by connection order. The last confirmed route wins. Ambiguous devices allow manual selection. |
| Restart offline with several presets on one device | The assigned default and downloaded correction survive. Temporary overrides clear. |
| Change presets, compare A/B, stack boosted bands and change sample rates | Listen for abrupt jumps, clipping, clicks or doubled filtering. Confirm skipped bands and applied headroom. |
| Switch between shared USB, exclusive USB and bit-perfect output | Check the bypass label and unchanged DAC volume controls. Verify sample integrity with a compatible receiver. |
| Join and leave shared playback | Confirm suspended gain settings and gradual cap restoration. Repeat with Speaker Mode on a branch that contains it. |
