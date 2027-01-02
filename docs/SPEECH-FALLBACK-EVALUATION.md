# Offline speech fallback evaluation — TA-001B P0-04

**Status:** evaluated, integration deferred to TA-002 with the reasoning
below. The directive requires evaluation of licensing, storage and device
performance BEFORE integrating a bundled fallback engine; this document is
that evaluation. No placeholder "fallback" feature ships — the shipped
behavior is the hardened system-engine layer plus honest, actionable
diagnostics and repair flows.

## What is shipped for "system engine cannot provide usable playback"

1. **Detection.** `TobiSpeaker` refuses to enter a playing state unless the
   engine accepted the utterance AND started producing audio (start
   watchdog), completes or fails each utterance (finish watchdog, Android
   error codes, `onStop`), and reports the exact reason in the Settings
   diagnostics panel (engine, language data, selected voice + gender, media
   volume, audio route, focus state, last error).
2. **Repair flows.** Missing voice data → *Install voice data* action
   (`ACTION_INSTALL_TTS_DATA`) and a link to the system TTS settings. No
   engine at all → explicit "no speech engine" state with the same actions.
   Muted media volume → "press volume up" guidance. Network voices are
   refused while offline-only mode is on (default), so confidential document
   text is never transmitted to an external speech service.
3. **Recovery.** Engine timeout/service death → `reinit()` rebinds cleanly
   from the failed state; the reading position is always kept and never
   advances on a failure (P0-04).

## Bundled-engine candidates evaluated

| Candidate | License | Storage | Verdict |
| --- | --- | --- | --- |
| **eSpeak NG** (via JNI) | **GPL v3** | ~2 MB engine, ~1 MB per voice | Rejected for now: GPLv3 makes the closed-source Tobi Assistant a derivative-work risk; Lightworld must take an explicit legal decision before shipping GPL code. Also metallic voice quality is a poor experience for hours of legal reading. |
| **Piper** (neural TTS) | MIT (code); voices vary (VOCAPI/CC-BY) | ~60–120 MB **per voice** | Best quality, license-compatible code — but no on-device validation is possible in the build environment, the APK is already 58 MB, and the pilot device is a mid-range phone. Unverifiable integration ≠ reliable fallback. Deferred to TA-002 with on-device measurement. |
| **RHVoice** | GPL/LGPL mixed | ~30 MB per voice | Same GPLv3 concern as eSpeak NG with worse platform integration. Rejected. |
| **Google TTS / Samsung TTS voice data** | Proprietary, preinstalled | 0 (system) | Not bundleable — but the supported path: both report offline-capable voices, and the repair flows above install them. The pilot device acceptance procedure (ACCESSIBILITY-TESTING-REPORT §TA-001B) verifies an offline voice is actually used with airplane mode on. |

## Why deferral is the honest call

- **Licensing**: the only small-footprint candidates are GPL; shipping them
  inside a proprietary APK is a legal decision for Lightworld Technologies
  Limited, not an engineering default.
- **Performance**: the build environment has no Android hardware. A neural
  fallback that might stutter or OOM on the pilot's device would make speech
  LESS reliable, violating the exact constraint this directive fixes.
- **No silent failure**: with the watchdog + diagnostics + repair flows, a
  broken system engine is now impossible to miss — the failure mode the
  owner hit (highlight moving, nothing spoken) cannot recur undetected.

## TA-002 acceptance gate for a bundled engine

1. Lightworld confirms the licensing position (Piper MIT preferred).
2. On-device measurement on the pilot phone: cold-start synthesis latency,
   sustained reading battery drain, RAM ceiling, and perceived quality with
   the pilot user.
3. APK size budget approval (each neural voice is 60–120 MB).
4. Fallback ordering: system engine (offline voice) → bundled engine →
   explicit "no usable voice" state; never a silent no-op.
