# Speaker Mode

Speaker Mode is experimental. It targets one host and 1–4 guests (2–5 phones total) on Android. Use built-in speakers. You can minimize Speaker Mode with the arrow or Back button to browse Home, Search, and Library while the room stays active; use **End room** or **Leave room** to disconnect. The room leaves the ordinary Mist player paused.

## Set up a room

1. In Mist, queue 1–60 tracks in playback order. Speaker Mode takes a snapshot of the whole queue from its first entry. For Offline Party, use Local songs or Downloads. Put the same complete files in Mist on each phone before meeting. A different tag, mix or encode changes the file hash.
2. On each phone, open **Speaker Mode** from the account menu, Settings, or a track’s three-dot menu. The same shortcut reopens a minimized room. Pick distinct display names and the same connection and music options. Choose **Host my queue** on one phone and **Find a room** on 1–4 guests.
3. On Wi-Fi or a hotspot, select the advertised host. If discovery fails, type one of the host’s local addresses including its port. If traffic between phones is blocked, change networks or use Nearby. Nearby requires Google Play services and chooses the radios. It can work without a shared network.
4. Compare each code in person. Confirm on both screens only if the codes match. Check that all expected phone names appear. The host sends track details, identifiers, readiness, master volume and timing messages. Each phone opens its own audio.
5. Choose **Room size** on the host while paused: **Auto** (default, dynamically 2–5 as guests join) or a fixed target (**2**, **3**, **4**, or **5**). When a fixed target is chosen, **Play together** waits until all selected phones join and report ready; extra phones beyond the locked target are declined.
6. Use the **Room volume** slider or the host’s hardware volume buttons to adjust volume for all joined phones (guests restore their previous media volume when leaving). Tap **Browse songs** (or minimize) to pick another song from Home, Search, or Library while keeping the room live; tapping a song replaces the room queue across all connected phones (windows larger than 60 tracks center around the tapped song), or tap **Load queue** to load Mist’s current queue. A missed acknowledgement triggers another countdown. An interrupted player can cause everyone to pause and prepare again. A disconnection requires an explicit host decision to continue with fewer phones (or for the dropped phone to reconnect before playback starts). A mid-song arrival waits for the next track or queue replacement.

Online rooms require internet and exact video IDs on the host’s queue. Each phone resolves those IDs with its own access and can fail independently. Online preparation covers the current item and attempts to buffer the next. Reopen setup to change connection or music mode.

## Architecture and compatibility

- **Protocol (`data/jam/speaker/SpeakerProtocol.kt`):** Strict `kotlinx.serialization` JSON frames (`<= 30 KB`) carrying `Hello`, `Queue` (with monotonic `revision`), `Roster`, `Volume`, clock `Ping`/`Pong`, `Cue`, `Report` (with measured `outputDelayMs`), two-phase `Plan` (with `maxOutputDelayMs`)/`Ack`/`Commit`, `Pulse`, and `Trouble`. `RoomClock` tracks RTT and uncertainty (`<= 120 ms` required before marking synced). **All phones in a room must run a matching protocol build**; older builds lacking `Signal.Volume` or `Signal.Queue.revision` cannot interoperate.
- **Room state machine (`data/jam/speaker/SpeakerRoom.kt`):** Single-threaded host/guest state machine enforcing dynamic or locked targets (`2–5`), late-join waiting, master volume clamping and replay on join, queue-revision checks, and per-phone start lead compensation (`maxOutputDelayMs - ownOutputDelayMs`) so faster phones wait for slower hardware warm-up times.
- **Session & UI (`playback/jam/speaker/SpeakerModeController.kt`, `SpeakerSession.kt`, `ui/jam/SpeakerMode.kt`):** A `@Singleton` controller keeps the room alive across navigation while `SpeakerModeOverlayHost` in `PlayerHost` renders the full room dialog or minimized banner. Before reporting `Ready`, online tracks buffer at least 20 s ahead (or the remaining duration), and each phone silently primes its decoder/`AudioTrack` (muted, audio focus acquired) to measure `warmUpMs` and avoid cold-start skew (logged under `SpeakerSync` without URLs or credentials). Countdown polling tightens to `<= 2 ms` in the final 25 ms. Audio Studio EQ, normalization, and app volume caps suspend while `isSpeakerModeActive` is true and restore on exit. While hosting, `MusicPlayer.speakerRoomInterceptor` routes song taps into `replaceQueue(...)`. Host `VOLUME_CHANGED_ACTION` events use `ContextCompat.RECEIVER_EXPORTED` with 400 ms echo suppression; guests restore their original `STREAM_MUSIC` volume in `close()`.
- **Line-of-sight setup note:** Wireless debugging / Wi-Fi pairing is not used by Speaker Mode; phones connect over LAN sockets (TCP port shown on host) or Google Nearby.

## Five-phone acceptance run

Repeat the offline run on home Wi-Fi, on a hotspot with mobile data disabled, and over Nearby with no shared network. Record phone models, OS versions, transport, per-phone delay and the results for each run. Repeat on a mix of screen sizes in light and dark themes, portrait and landscape.

- Put a different recording with the same title at the end of one guest’s queue. Confirm that the missing or different file is flagged before track one. Try a truncated file, an unreadable file and an unsupported codec.
- Delay one guest and check that the other four stay silent. Reject a mismatched pairing code. Attempt a sixth device and confirm that the existing room stays intact.
- Repeat pause, resume, seeks and track changes. Check automatic transitions, the end of the queue and late arrival. Drop a guest during countdown and mid-song. Confirm that its name appears and that playback waits for the host. Interrupt audio with headphones or an incoming call.
- With internet available, exercise Online separately. Throttle one guest until it buffers. Check that the group stops and prepares together. Verify next-track failures cannot start four independent players.

## Measure audible spread

1. Run `python3 docs/speaker_timing.py --create clicks.wav`. The test file contains two brief impulses three minutes apart. Start at low volume. Import the identical WAV on each phone.
2. Place an isolated close microphone the same distance from each speaker. Record all five channels on a common clock, starting shortly before pressing Play. Capture both clicks. Export five mono 48 kHz, 16-bit PCM WAV files with exactly the same timeline and untrimmed leading silence. Independent recorder clocks or manually aligned exports invalidate this measurement.
3. Run `python3 docs/speaker_timing.py --measure host.wav a.wav b.wav c.wav d.wav`. The first click must be in the first six seconds. Inspect each waveform for noise, clipping and cross-talk. The script estimates onset at half the local peak and reports the earliest-to-latest spread at both clicks. It exits with status 1 if either spread is at least 10 ms.
4. For a consistently early phone, add the difference from the latest phone in **Speaker delay** while paused. Repeat several times. Changing offsets between clicks indicate drift. Check a full song by ear too. An audible echo or a missed target keeps the mode experimental. Player timestamps and simulated clients cannot establish audible sync.

Run the deterministic tests with `./gradlew :app:testDebugUnitTest --tests 'com.lastwave.app.data.jam.speaker.*'`.
