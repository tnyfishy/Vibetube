# Experimental video summaries

## AI opt-in and comment translation

AI is off by default. The same persisted switch appears in Settings → Content and notifications and in the Welcome screen's Setup choices. Enabling it exposes the Summary chip and switches comment translation to Gemini. Disabling it hides Summary, selects the original Google Translate route, and cancels pending Gemini work through a shared service-level access gate. The key remains encrypted and can be managed from either setup/settings or the Summary sheet.

Visible non-Vietnamese comments are translated automatically, matching the previous default-translation behavior. AI translations are labeled and can be toggled back to the original. AI and default results have separate bounded memory-cache keys. Gemini comment requests are serialized. While AI is enabled, errors keep the original comment visible with a retry action instead of silently switching to the default translator. Transient network/empty-response failures get one AI retry; quota exhaustion backs off for a minute. Saving or removing a key invalidates AI translations and the quota cooldown. The default translator is used only while AI is off.

The video action row includes a Summary chip immediately after the like/dislike pill. Its sparkle icon is static. The sheet supports Vietnamese and English resources and requests a summary in the app's current language.

Gemini is integrated through `models.generateContent`, using `gemini-3.5-flash-lite` and a public YouTube URL. The phone sends only a short prompt and the video URL; it does not download/upload the video or run a local model. Live streams are disabled. Google currently supports public YouTube videos, with availability and quotas controlled by Google.

The first use asks for a Gemini API key. No shared provider key ships in the APK. Obtain a key from [Google AI Studio](https://aistudio.google.com/apikey), using a project on Google's free tier if free usage is required. A paid-enabled project follows Google's billing rules; the app cannot force a paid-enabled key to be billed as free. The sheet explains the provider and free-tier data-use policy before generation.

The key is encrypted with a dedicated Android Keystore AES-GCM key and stored through AtomicFile in the app's no-backup directory. It is masked while editing, excluded from URLs and logs, and removable from the summary sheet. A missing or invalid key, quota exhaustion, an inaccessible video and an empty response have distinct messages. Summary requests have no automatic retries; comment translation retries a transient failure once. There are no redirects or paid-model fallbacks.

Only an explicit Generate action requests a video summary. Closing the sheet, changing video or stopping the activity cancels pending summary work. Results are cached in memory for at most 20 video/language combinations. Summary output is selectable and bounded; neither the API key nor summaries are added to the feed-cache database.

## History resource use

- Date parsing/filtering stays off the UI thread and checks cancellation every 128 entries.
- The next network history page is not requested when the history window loses focus or its lifecycle leaves RESUMED. An already-running request can complete; its results remain available for resuming.
- Ordinary pagination ignores empty/unlaid-out lists rather than repeatedly prefetching while data is prepared.
- Wavy loading has a fixed layout slot, is removed when idle, and requests a preferred 30 fps for its own drawing. This is a platform hint, not a guaranteed device-wide frame cap.
- Result fades use ModulateAlpha compositing to avoid allocating a full-list offscreen buffer for opacity.

## Validation

The targeted data/history, comment and summary UI suite has 76 passing tests. Tests cover opt-in persistence, service-level blocking/cancellation, default/AI routing, cache separation and quota backoff. Gemini HTTP tests use MockWebServer and cover video and text-only translation request structure, visible-response parsing, key/quota/video errors, empty responses, diagnostic key redaction and absence of automatic retries. Compose tests cover key setup and hiding AI controls while disabled. The Content/settings switch and preservation of the existing encrypted key were also checked on the connected phone.

A real-device generation with the user's key returned a Vietnamese summary with timestamps. Gemini 2.5 Flash-Lite initially returned HTTP 404 for new users, so the implementation now uses Gemini 3.5 Flash-Lite, which Google lists as free-tier eligible. The video input uses low media resolution and 0.2 fps frame sampling; the service still processes the supplied video's audio. These settings reduce video input work and token use, rather than processing every default-rate frame.

A USB debug run on M098FE / songyuan (Android 17), filtering to 1 September 2026, recorded P99 frame time of 6 ms, with 1 current-metric janky frame out of 6,216. Five additional idle seconds produced no new application-rendered frames (the count stayed at 6,216). This is a single gfxinfo observation, not a battery-energy measurement or a controlled CPU/GPU benchmark. The first far-date result was observed at 31.2 seconds; cold history access remains constrained by sequential YouTube pages. Raw captures are in `app/build/qa/history-dates/resource-filter-gfxinfo.txt` and `resource-filter-idle-gfxinfo.txt`. The temporary USB stay-awake setting used for testing was restored to its original value.

References:
- [Gemini generateContent API](https://ai.google.dev/api/generate-content)
- [Gemini public YouTube video input](https://ai.google.dev/gemini-api/docs/video-understanding#youtube)
- [Gemini pricing/free-tier eligibility](https://ai.google.dev/gemini-api/docs/pricing)
- [Compose preferredFrameRate](https://developer.android.com/reference/kotlin/androidx/compose/ui/preferredFrameRate.modifier)
