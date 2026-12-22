# Canopy for Android

Canopy is a Kotlin/Jetpack Compose Android app. Its interface, reactive state,
relay transport, public cache/search, navigation, media and file selection run
natively. The APK contains no React application, JavaScript bridge, web assets,
WebView UI or website fallback. The React website remains a separate application.

Android 11+ is supported (min 30, target 36). Install Amber separately. Identity
keys remain in Amber; Canopy never accepts an identity nsec. Public profiles and
events open without signing in. Signing, account switching, reactions, publishing,
profile/list edits and upload authorization use native NIP-55 Activity Results.

## Architecture and security

- `Protocol.kt`: immutable event contracts, exact-request hash/Schnorr validation,
  NIP-10, list preservation, discovery and primary-library NIP-19 links.
- `RelayTransport.kt`: OkHttp NIP-01 sockets, bounded verified ingress, socket
  generation isolation, subscription cleanup/retry, distinct EOSE and first-OK
  publication. Uncertain record reads cannot erase replacement-list content.
- `Storage.kt`: bounded SQLite public events and account-scoped preferences.
  Wallet credentials use Android Keystore AES-GCM with the account as associated
  data. Android backup/transfer is excluded. Identity signing keys are never stored.
- `CanopyModel.kt`: lifecycle-aware Flow state, following-only feeds, read/write
  preferences, profile refresh, publishing and serialized replacement changes.
- `AmberSigner.kt`: explicit Amber intents, account binding, one correlated bounded
  request, cancellation/rejection/timeout errors and exact immutable verification.
  ViewModel retention handles rotation. Orphan results after process death are
  discarded; drafts persist and require a new publish action.
- Native Compose screens use Android navigation and share/clipboard/photo picker
  controls, Coil images and Media3 video. All network media must use HTTPS.
- Quartz and ACINQ supply NIP-19, NIP-04/44 and secp256k1 primitives. Identity
  encryption, when requested, stays in Amber; NWC uses only its scoped wallet
  authorization, with its own relay pool and verified correlated responses.

See [PARITY.md](PARITY.md) for the complete source-derived feature checklist.
NStack backup requires the website's browser-mediated authority. Native Canopy
shows this limit and does not access Tower credentials. Live payments and physical
devices require separate validation; tests never silently post to public relays.

## Wallet

The bottom **Wallet** tab uses the signed-in account’s encrypted, device-local NWC connection. Save it in Settings if needed. Balance, Receive and Send require the wallet to grant `get_balance`, `make_invoice` and `pay_invoice` respectively. The home screen checks the balance independently of the payment controls. In Receive, tap Amount / Note for a fixed whole-sat mainnet BOLT11 invoice with an optional description. Show the QR, copy it or share it. Check History for settlement.

With `get_info`, Receive shows the registered `lud16` Lightning Address and a reusable QR. If the connection has no address, you can still request an invoice by entering sats and tapping Create invoice. History uses `list_transactions` for up to 20 entries, including unpaid invoices. Tap Reload to check settlement.

Balance and History show the last successful result while refreshing. Check the last update time, particularly when the wallet is offline. The displayed snapshot cannot authorize a payment or confirm current settlement. Android Keystore AES-GCM protects the two device-local snapshots, each bound to the signed-in account and its saved wallet connection. Removing or replacing that connection clears both. The snapshots contain only the last update times, balance, and recent transaction directions, amounts, dates, fees and statuses. They exclude invoices, descriptions, payment proofs and wallet credentials.

Swipe the bottom bar to reveal Wallet. Four full tabs and half the next tab fit at standard widths. The floating compose button is hidden in Wallet.

Send opens the camera scanner. Use the keyboard, clipboard or photo buttons for manual entry, paste or local QR decoding. Enter a fixed whole-sat mainnet invoice or a Lightning address such as `name@example.com` and a whole number of sats. Review the destination and amount before confirming. Canopy requests a matching invoice from the address provider over HTTPS when you tap Review. Ordinary address payments verify the hash of the provider’s exact LNURL-pay metadata. Wallet of Satoshi also supports a recipient-matched description. Nostr zaps verify the hash of the exact signed kind 9734 request instead. Both require a matching amount, a valid checksum and an unexpired mainnet invoice. Wallet fees and limits apply. The wallet validates signatures and routes payments. Canopy checks the returned preimage against the invoice hash. It never retries automatically. In-memory duplicate protection survives navigation and rotation but clears on process restart. If the outcome is uncertain, check your wallet before trying again.

## Build and test

Install Java 17+ and Android SDK 37.2/build tools. Compilation uses SDK 37.2 because
current maintained Quartz/Compose artifacts require it; this does not require a
newer Android device. Runtime target stays API 36. Gradle, Kotlin, Android plugins
and all libraries are pinned in the project. Set `JAVA_HOME` and `ANDROID_HOME`.

```sh
./android/gradlew -p android assembleDebug testDebugUnitTest lintDebug
./android/gradlew -p android connectedDebugAndroidTest
npm run check
```

Debug builds use `com.wingman.canopy.debug`, so they can coexist with the release.
Native unit tests cover immutable signed requests, replacement preservation,
NIP-19 links, thread/discovery/notification logic, and controlled TLS WebSocket
acceptance/race/EOSE behavior. Instrumentation exercises native navigation,
search/saved/thread/draft behavior and persistent/encrypted storage with signed
offline fixtures. It does not publish those fixtures.

For a simulated wallet run, pass `-e controlledWallet true` to AndroidJUnitRunner
and select `com.wingman.canopy.ControlledNativeTest`. This exercises encrypted
balance, invoice creation and proof-checked payments for invoices, Lightning
addresses and signed zaps against controlled HTTP responses and a local TLS relay,
without Amber, real funds or an existing wallet connection.

## Release signing and publication

The update identity is `com.wingman.canopy`. Keep the established APK certificate;
the APK signing key is separate from the broker's Nostr publisher identity.
Private signing material must live outside the checkout in an owner-only durable
directory. Never print passwords or commit/export signing material.

```sh
CANOPY_SIGNING_DIRECTORY=/private/signing/directory node scripts/android-release.mjs
```

The script privately supplies signing values and builds/tests/lints the release.
Install and test that exact signed APK with real Amber before publication. Use
`-PnativeReleaseTests` with `connectedReleaseAndroidTest` when running the native
instrumentation suite against a signed release; supply signing environment through
the same private wrapper rather than pasting secrets into shell commands.

Confirm greater version/code, APK hash, certificate continuity, native startup,
Amber login/sign/reject/encrypt/decrypt, offline/reconnect behavior and native
navigation/media/back/deep links. Check APK contents for web assets and the final
manifest/package/signature. Compilation is insufficient for parity acceptance.

Use `scripts/export-public.mjs` for a fresh reviewed clean source export, which
includes Kotlin, Compose resources, tests and these product docs. Never publish
this checkout's private Git history. Review the exact export, then commit/push
only its clean public main and attach the tested APK/checksum to a greater release.

Canopy's Zapstore ownership is now Pete's Nostr identity, pinned in `zapstore.yaml`; the Android package and certificate are unchanged. Future publications use the enrolled native AP Vault release helper (`scripts/publish.ts` in that checkout) and its `docs/PUBLISHING.md`: prepare the verified public APK's application/asset/release triple, sign, independently verify, publish and read back the exact reviewed events. The active certificate ownership proof already exists; ordinary releases must not regenerate C1 proofs. Review renewal or ownership changes separately.

`scripts/zapstore-release.ts` and `android/release-policy.json` retain the legacy Rick broker workflow for audit/readback. Its signing and publication intentionally hold after the transfer, including retained signed events; do not change that policy or bypass its guard to simulate owner authority. No raw Nostr key, nsec or bunker fallback is allowed. Reconcile uncertain delivery before retries and verify current catalog attribution and anonymous APK download hashes separately from relay acceptance.

Protocol documentation: [NIP-55](https://github.com/nostr-protocol/nips/blob/master/55.md),
[Amber](https://github.com/greenart7c3/Amber),
[Quartz](https://github.com/vitorpamplona/quartz),
[ACINQ](https://github.com/ACINQ/secp256k1-kmp).

The legacy Zapstore broker adapter checks the complete official-relay certificate-claim snapshot before each signature and each publication, including retained signed events. A foreign publisher claim, ambiguous history or incomplete query holds publishing. This conservative Nostr-signature check is not app-key verification or a global ownership proof. After an ownership transfer, publish through the authorized owner's AP Vault workflow; never regenerate or replay old-owner certificate claims.

## Published Blossom profile list

Settings provides a separate public BUD-03 editor: load the newest list, edit/reorder HTTPS servers, review and explicitly confirm publication through Amber kind `10063`. Local upload overrides remain separate and retain existing reset/storage behavior. Login and reset do not publish. Publication preserves unknown tags and retained server-tag extensions, uses empty content, and requires at least one server (up to eight). Paths are preserved; credentials, queries, fragments and duplicates are refused. Bounded parallel queries use completed verified responses from available read/write relays before and after signing. At least one usable EOSE is required. Incomplete coverage and cached lists not returned by responding relays stay visible and require explicit informed confirmation; no-list results describe only responding relays. The newest verified cached list is retained. Local URLs can be copied into a first draft without publication; stale or future-dated baselines block replacement. Signer cancellation and missing relay ACK retain edits in the open editor. Account switching clears the editor, including any publication confirmation.

### Launcher icon and fonts

The launcher, store and in-app mark come from the voxel master `public/brand/voxel/canopy-icon-512.png`, which stays unchanged. `android/icon.png` is a byte copy for the store listing. The adaptive foreground (`mipmap-*/ic_launcher_foreground.png`) scales the master so every artwork pixel sits within a 32dp radius of the centre, inside the 33dp safe zone, on a matching `#0b1122` background layer; the master's navy edge is feathered so no seam shows under any launcher mask. API 33 adds a luminance-derived monochrome layer for themed icons. Legacy `ic_launcher`/`ic_launcher_round` fallbacks are the central 72dp of the composed icon at 48/72/96/144/192px. `drawable-nodpi/canopy_voxel.png` (384px) is the in-app mark. Regenerate all of these together from the master.

Geist and Geist Mono (`res/font/geist*.ttf`) are lossless TTF conversions of the website's OFL variable fonts in `src/assets/fonts`; the licence is in `res/raw/geist_ofl.txt`. Newsreader remains for the optional Serif reading face.

### Display and feed preferences

Text size, line spacing and typeface (`DisplayPreferences` in `Theme.kt`) and the home feed "Show replies" switch are device-local preferences shared by every account, like the website's. They are never published or synced. Reply detection is `Event.isReply()` (NIP-10 marked, positional and `a` references); quotes and mention-only notes are kept.

## Finding missing notes and names

Canopy checks the signed note ID and expected author before displaying a reaction target. It combines inline NIP-19 links with NIP-18 quote tags. The local public database keeps notes by ID independently of the in-memory feed limit, including your own signed posts. It stores the latest profile with its avatar URL and the latest relay list by author. Clearing the public cache removes these records and relay lookup history. Public notes can accumulate until you clear them. Upgrading preserves existing records. An older version may already have discarded some notes.

Visible items share a queue of up to 128 pending requests. Each batch handles up to 32 requests. After local lookup Canopy queries configured read and write relays, then tries up to four temporary public WSS destinations from hints and author write lists. Temporary connections receive only the relevant queries and never publish. Relay operators can see your IP and the IDs you request. Production relay connections require public addresses and refuse redirects, including after saving a suggestion.

**Use Primal for missing notes and profiles** is off by default. Enabling and saving it allows unresolved public IDs and profile keys to reach Primal’s cache at `wss://cache2.primal.net/v1`. This may reveal reading interests. Canopy requests exact IDs with `events` and exact keys with `user_infos`, ignores auxiliary records and verifies event signatures locally.

**Suggested relays** ranks up to eight candidates by distinct followed authors advertising each outbox, additional coverage beyond configured relays, unique recovered event IDs, matched query rate, average time and recency. A completed query with no matching event counts only as completed. Counts describe this device’s public lookup history. Choose **Add Read**, **Add Write** or **Add Both**, then **Save settings** to apply the change.

For the opt-in live fixture, run `CANOPY_LIVE_PRIMAL=1 ./android/gradlew -p android testDebugUnitTest --tests '*RecoveryTest' --rerun-tasks`. The test sends one public note ID and one public author key. The offline instrumentation test `RecoveryDeviceTest` uses a separate disposable database and a generated signing identity.

## Fullscreen media

Tap an image or Play video in a feed or thread to open the dark fullscreen viewer. Images start fitted to the screen. Pinch around a point to zoom, drag to pan and tap to reset. Zoom reaches at least 6× and can go further for narrow or panoramic images. Video controls appear on tap. Leaving the app pauses playback. Close or Back returns to the same note. Hold an inline or open image to copy a PNG for apps that accept image paste or save it to Pictures/Canopy via MediaStore. Both actions export a still image at up to 3072 pixels per side, independent of zoom. Clipboard files use temporary app cache storage.

Run ImageActionsTest on API 31 or later for wide and tall screen pixel checks, pinch, pan, reset, inline copy, Android rich-content paste, gallery readback and Back.
