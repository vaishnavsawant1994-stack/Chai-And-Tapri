# CT-07 bounded one-utterance retry — 3 December 2026

## Change

The opt-in foreground re-arm policy now backs off after consecutive Android `SpeechRecognizer` no-match and speech-timeout outcomes. After the first, second, and third consecutive misses, the next distinct capture may be scheduled after 1, 2, and 4 seconds respectively. A fourth miss stops automatic capture and leaves the operator with the visible Listen/type fallback. Apply and Reject reset the miss count and retain the short 650 ms opt-in re-arm. Explicit Start, Resume, and Listen also reset the count. Other recognition failures and unresolved transcripts never auto-rearm. Stop, pause, app backgrounding, route loss, maintenance, and disabling auto-listen continue to cancel scheduled capture.

The status label reports the actual scheduled delay and only says that automatic listening is paused after retries have stopped. Each start still invokes Android's single-utterance `SpeechRecognizer`; this does not implement uninterrupted or background continuous recognition.

## Verification

- Kotlin JVM suite: **109/109 passed**, 0 failures/errors.
- API 37 isolated emulator instrumentation: **1/1 passed** for `voiceCounterAutoRearmsOnlyAfterManualReviewAndStopCancelsNextUtterance`. The test verifies opt-in default, reviewed order creation once, Stop cancellation, scheduled retry at the three-miss state, accurate four-second status, stop after the fourth miss, and no extra order from recognition failures.
- `assembleDebug`, `assembleDebugAndroidTest`, and `lintDebug`: **BUILD SUCCESSFUL**; lint **0 errors / 202 warnings**.
- The complete connected Android regression was not run for this change. A Gradle invocation with class/method properties started the custom `OfflineQualificationRunner`'s broad suite instead of honoring the filter and was stopped; the focused test was then run directly with Android's instrumentation runner and completed successfully.
- Node and PostgreSQL backend suites were not rerun for this Android-only slice. The preceding commit's CI run [47123323092](https://github.com/vaishnavsawant1994-stack/Chai-And-Tapri/actions/runs/47123323092) passed all three configured CI jobs; CI for this commit remains the next remote check.

## Limits

No physical headset, microphone-source, device battery, noisy-shop accuracy, uninterrupted recognition, or real-shop behavior was tested. This is a safety and retry-behavior improvement to the existing Android prototype, not Mode B2 qualification.
