# Canopy

Canopy is a lightweight, mobile-first Nostr web client for NBrowser and ordinary browsers with a NIP-07 extension. It uses Applesauce for reactive event storage, relay subscriptions, profile models, event creation, signing, and publication.

## Security boundary

Canopy never accepts, imports, derives, logs, or stores a Nostr identity private key. Login calls `window.nostr.getPublicKey()` and every post, reply, like, repost, contact-list/profile update, bookmark-list update, and zap request calls `window.nostr.signEvent()` through the NIP-07 boundary. Browser persistence contains public local-search records and per-account preferences, including an explicitly saved NWC payment capability. It never contains the user’s Nostr identity private key or media blobs. NWC capabilities are masked in the interface and encrypted to the user with NIP-44 before any remote backup.

The home feed is built from the signed-in account's current kind-3 contact list. Applesauce's reactive contact and timeline models are composed with RxJS so account/contact changes replace the active author subscription instead of leaking global notes into the feed. Profiles are resolved as they arrive; clicking an author opens a reactive, single-author post feed; and notifications open an in-app NIP-10 conversation view rooted at the referenced note.

Canopy prefers every valid relay in the signed-in account's current NIP-65 kind-10002 list, respecting read/write markers, and falls back to signer hints plus documented defaults only when no usable profile list is available. The header account menu provides per-account relay and Blossom server overrides plus a reset to profile defaults. The centre Post button opens a modal composer; image attachments upload to the configured Blossom servers with kind-24242 authorization signed through `window.nostr` before their URLs are included in the note.

The Canopy wordmark returns to the home feed and scrolls to its top. Pulling down from the top restarts the reactive relay subscriptions to request fresh notes. Note actions use consistent inline SVG icons so rendering does not depend on platform emoji.

## Design system and reading controls

The browser interface follows the Ambulando artefact kit ([andymdavid/ambulando-artefacts](https://github.com/andymdavid/ambulando-artefacts), kit 0.3): its token names and roles, violet primary with lilac emphasis, orange only for attention (unread badges, zaps, warnings), Geist and Geist Mono, 4–64px spacing steps and 6/12px radii, sentence-case headings and a 12px floor for anything a person must read. Canopy replaces the kit's near-black neutrals with deep navy. Geist and Geist Mono are bundled from the kit under the SIL Open Font License (`src/assets/fonts/Geist-OFL.txt`); no third-party font service is contacted.

**Text and display** (account menu, or the **Aa** header button on wider screens) sets text size (14–20px), line spacing (compact, default, relaxed) and typeface (Geist, System, or Serif for note text only). The choice is stored per browser in `canopy.display.v1`, applies before first paint, and never touches account, network or wallet settings. Every length is in rem so the whole interface scales with it; touch targets stay at least 44px and small text at least 12px at every size.

Phones and tablets use a bottom navigation bar; screens 900px and wider use a labelled sidebar with the Post button. Note actions are Reply, Repost (a menu with Repost and Quote), Like, React, Zap and Save. They show labels when the card is wide enough and become a tidy 3×2 grid when six icons cannot share a row. The note menu includes **Zap a custom amount…** alongside long-press, right-click and Shift+Enter on Zap.

## Reactions

Reactions follow NIP-25 with NIP-30 custom emoji. **Like** publishes `+`. **React** opens a picker with quick reactions, a searchable emoji list, the account's custom emoji, and an **Any emoji** field that accepts any single Unicode emoji (ZWJ sequences, skin tones, flags and keycaps included). Custom emoji come from the account's NIP-51 kind 10030 emoji list and the kind 30030 sets it references. A custom reaction carries exactly one `:shortcode:` and one `["emoji", shortcode, url, set-address?]` tag. Every reaction's `e` tag carries a relay hint and the reacted note's author, with `p` and `k` tags.

Notes show grouped reaction chips (one vote per person per reaction, likes first); tapping a chip adds the same reaction. `+` and empty content count as likes, `-` as a dislike, and other emoji display as themselves. Custom emoji images render only from HTTPS URLs; anything else is shown as text and cannot be re-sent. `:shortcode:` in note text renders as an image only when the note carries the matching emoji tag. Activity shows the reaction itself. Reactions for visible notes are kept live through one subscription per relay set, backfilled with a two-minute freshness window, retried after failures and refetched on refresh or relay changes. Reactions are additive: Canopy does not publish NIP-09 deletions to undo them.

## Content warnings and mutes

Notes with a NIP-36 `content-warning` tag stay covered, showing the reason, until **Show note** is chosen. Public `p` entries in the account's newest NIP-51 kind 10000 mute list hide those authors from the home feed and Activity. Canopy reads the mute list but does not edit it, and encrypted private mute entries are not decrypted.

## Known gaps

Canopy is a focused daily-driver client, not a complete Nostr implementation. Not yet supported: direct messages (NIP-04/NIP-17), deleting notes or reactions (NIP-09 kind 5 would also need adding to the signer allowlist), muting from the interface, long-form articles (NIP-23) beyond saved addresses, hashtag and global feeds, remote signers (NIP-46), push notifications, and kind 17 reactions to websites.

## Signer startup and session restoration

Canopy passively watches for the complete NIP-07 surface, including late injection after NBrowser finishes loading the document. Missing-signer guidance updates automatically without a reload. NStack readiness is independent and does not authorize login. A remembered session makes one automatic restoration attempt per document; a denied or locked signer stays retryable through **Continue with Nostr**. First-time visitors are never prompted automatically. Relay hints are requested after public-key approval.

Connection attempts are single-flight. Bridge replacement/removal, account-change handling, unmount and **Sign out** invalidate pending account results. Sign out removes remembered reconnect intent, preserves saved per-account preferences, and prevents later injection from reconnecting automatically in that document. Same-account bridge replacement, temporary removal or locked-signer errors preserve the authenticated route, mounted dialogs and drafts. Account-bound operations resolve the current bridge and check its public key before signing/encryption and after asynchronous results; stale or different-account results are cancelled before publication or restoration. Verified account changes revoke the old session and require **Continue with Nostr** again. Optional NIP-44 support is feature-detected on the current bridge. All signing remains through `window.nostr`.

## Following cache maintenance

Canopy keeps a public, per-viewer following snapshot in browser-local storage. On a signed-in visit it catches up a due NIP-02 kind-3 sync every 72 hours, then uses the newest healthy snapshot for a due kind-0 profile refresh every 24 hours. It rechecks every 15 minutes while the page is visible and online, and when the page becomes visible or returns online; a closed browser does not run these schedules.

Profile metadata is requested sequentially in batches of 100 through deduplicated active read relays and inserted into the shared Applesauce event store. Every valid followed pubkey gets a fallback local-search person record before metadata requests begin. Failed or partial relay work keeps the previous snapshot, profile data, and successful timestamps, records the current error, and retries when next due. Search shows both last-successful times, the following count, progress/errors, and a single-flight **Refresh now** action that forces both stages.

Other-user profiles expose an optimistic Follow/Following control backed by the signed-in user's newest NIP-02 kind-3 event. Replacements preserve the existing content, relay/petname fields, and extension tags; rapid changes serialize against the latest successful signed replacement. The account menu also provides a public-profile editor for standard kind-0 metadata. It removes blank managed fields, requires HTTPS media/website URLs, and preserves unknown properties from valid prior metadata.

## Bookmarks and network discovery

The five-position navigation is Home, Search, centre Post, Bookmarks, and Activity. Bookmarks reads the signed-in account's newest NIP-51 kind-10003 list from active read relays and resolves public `e` entries through the existing event store and relay pool. Replacements preserve the complete existing content and every unrelated tag—including encrypted/private content, `a` article addresses, and extension tags—and add or remove only the selected note's `e` tag. Optimistic updates are serialized so rapid actions use the freshest successfully signed list; a total relay failure rolls back only that note's control.

The same destination shows recent NIP-84 kind-9802 highlights and LookMarks-compatible 👀 signals from the current kind-3 follow list. Highlights retain their `e`, `a`, `i`, or `r` source, context, and comment. LookMarks accepts only kind-7 👀 reactions, kind-1 👀 NIP-10 replies, and kind-1 👀 NIP-18 quotes, then deduplicates their targets. Discovery subscriptions are capped, account/relay reactive, and disposed when their view inputs change.

## NStack discovery

When NBrowser injects the connection-autofill `window.NStack` bridge, the account menu first requests origin-scoped discovery and only then lists the NStacks and workspaces approved for Canopy. A selected workspace is accepted only when it contains the supported method surface and a complete safe descriptor: a canonical HTTPS Tower endpoint, the real workspace ID, and public workspace/service npubs. Canopy imports those fields into the same browser-local network/service configuration as its relay and upload settings, never NBrowser's origin-specific aliases. Browser `change` events invalidate the imported destination and require fresh consent; compatibility is feature-detected rather than pinned to a numeric provider version.

`window.NStack` is connection autofill, not service authority. Canopy does not request capabilities or accept tokens, credentials, keys, cached signatures, or signing responses from it. Authentication and event signing continue through ordinary `window.nostr`. Feeds/posts use the account's configured public relays; uploads use its configured Blossom servers.

## Private settings backup

**Save settings** validates and saves the network form, zap defaults, and any newly entered NWC URI together in one atomic per-account browser record. **Connect wallet** also saves the wallet independently. A failed local write is shown as a failed save, rather than pretending the preference will survive reload. Existing valid browser-local preferences migrate without requiring the user to re-enter them.

The small layers icon immediately beside relay status opens compact backup controls. Its accessible label, title and status dot distinguish local/unsynced, pending, encrypted backup, and connected-but-empty states. When NStack is present without a selected destination, **Connect your NStack** opens the consented workspace selector. The app detects late injection, readiness, visibility/online changes, and bridge/account changes. A changed/revoked connection requires a fresh selection. Denied or failed sync pauses automatic attempts until an explicit retry or connection change; it does not repeatedly open discovery consent. Account checks also run while sync is paused, and late results from an old identity or destination cannot restore into the new account.

Canopy uses the native Tower PG app-row surface:

```text
/api/v4/flightdeck-pg/workspaces/{workspaceId}/apps/{canopyAppNpub}/db/settings-v1/rows
```

The public Canopy namespace is derived from SHA-256 of UTF-8 `org.wingman.canopy.app-namespace.v1:1`, the first counter starting from zero whose digest lifts to a secp256k1 point. Its hex public identifier is `2b6ea3734328c87e8dcdb9c4b51902041ac8a403eb3c3b1710a61c50da68de50`; `CANOPY_APP_NPUB` exports the Bech32 representation. This is a public release namespace with no bundled signing secret. A workspace manager must enable it with `storage.private` and `app_rows.private_only`. The backup controls offer **Enable Canopy backup** when registration is missing; permission denial remains visible and a member can ask a manager to enable the namespace. No shared contract or host-storage fallback is used.

Every request has a fresh kind-27235 NIP-98 signature for the exact URL, method and JSON payload hash through `window.nostr`. Each private row contains only a schema marker and the complete settings snapshot encrypted user-to-self with `window.nostr.nip44`. Restore checks workspace, namespace, private ownership, schema, account and field validity before applying any settings. The browser destination itself is local consent-bound configuration and is not restored from a backup. All portable app preferences are included: read/write relays, Blossom servers, NWC payment capability, default zap amount and default zap message (including empty messages and explicit removals). Device-local exclusions are remembered-login consent, selected NStack connection and legacy selector, following-cache refresh/check timestamps, notification-read checkpoint, IndexedDB public search/identity/event records, and backup success checkpoints. Public profile/contact/bookmark events remain relay-backed data; media is not a preference. Identity keys and authorization signatures are never backup inputs.

The app-row PATCH API has no compare-and-swap guard. Canopy therefore appends immutable snapshots and reads before writing. Independent network, NWC and zap registers merge by logical edit clock; concurrent edits within the same register have a deterministic tie-break, with removal winning equal-clock ties. Explicit removals/reset are tombstones, so a stale snapshot cannot resurrect a wallet. Legacy preferences have lowest priority and empty first-device defaults never overwrite a remote backup. Changes made during upload remain pending and trigger another pass. Unchanged snapshots are decrypted once per mounted account/destination and cached only in memory.

Canopy syncs meaningful settings edits after a 400 ms quiet period, or when 24 hours have elapsed since the last successful sync. A local SHA-256 fingerprint and success time are scoped to the account and canonical destination; reloads do not trigger redundant remote reads. Startup, visibility/online events and a one-minute local due check evaluate this schedule; fresh devices or destinations restore immediately. Failed writes never advance the checkpoint. Closed browsers do not sync. Recovery reads at most 1,000 immutable rows (50 per page), then pauses with a maintenance message rather than applying a partial history. There is no automatic history pruning. Removing a wallet removes the active preference across synced devices; it does not revoke the capability at the wallet or erase historical encrypted snapshots. Same-register concurrent edits resolve deterministically; independent registers are preserved.

NBrowser must approve the exact hosted origin and permit Nostr event kinds `0`, `1`, `3`, `6`, `7`, `9734`, `10003`, `24242`, and `27235` for settings storage authentication. NIP-44 self-encryption/decryption also requires browser consent. An ordinary NIP-07 browser without NStack or NIP-44 remains usable with local settings and explicit unsynced status.

Zaps use the recipient's NIP-57 Lightning address. Canopy signs the zap request, checks that the HTTPS provider returned an unexpired mainnet invoice matching the amount and signed request hash, and pays using the saved NIP-47 NWC connection, WebLN, or a copyable external-wallet invoice as available. NWC's scoped payment key remains distinct from the user's identity signing key.

## Development

```sh
npm ci
npm test
npm run build
npx playwright install chromium
npm run test:browser
```

Set `CANOPY_BASE_URL=https://your-managed-origin.example` when running the browser smoke against an already-built hosted version.
Set `CANOPY_TEST_PORT=4187` (or another free port) when the default local browser-test port is occupied.

The production output is static in `dist/`. No application database or backend is required.

The managed app serves `dist/` from this checkout on every request, so `npm run build` and `npm run check` in that checkout publish immediately. To validate without activating, build into an ignored directory and point the test server at it:

```sh
OUT=$PWD/tmp/docs/handoffs/canopy-build
CANOPY_BUILD_OUT_DIR=$OUT npm run check
CANOPY_DIST_DIR=$OUT CANOPY_TEST_PORT=4197 npx playwright test
CANOPY_DIST_DIR=$OUT CANOPY_SHOT_DIR=$PWD/tmp/docs/handoffs/shots npx playwright test --project design-chromium
```

Each build records its identity, the `package.json` version plus the source commit (suffixed `-modified` when tracked files were uncommitted, or set with `CANOPY_BUILD_COMMIT`). It appears at the foot of the account menu, in `dist/build.json`, and in `/api/health` as `build`. The health field needs the running server to be restarted after this change.

The `design-chromium` project checks layouts at 320, 390, 820 and 1440px and at both text-size extremes: no sideways scrolling, overlapping controls, focus hidden behind navigation, text under 12px, or touch targets under 44px. It also covers keyboard reach and NIP-25/NIP-30 reaction tags. Its fixture signs only with a throwaway key and blocks every WebSocket and non-local request. `CANOPY_SHOT_DIR` saves a screenshot of each screen.

## Managed activation

Register the repository/build command with Autopilot's managed app runner, then add the resulting HTTPS launch origin to the NBrowser/Tower WApp signer trust profile with kinds `0`, `1`, `3`, `6`, `7`, `9734`, `10003`, `24242`, and `27235`. Do not serve this app from an unapproved or changing origin: NBrowser signer access is exact-origin scoped.


### Public links

Direct `/profile/<npub>` and `/event/<nevent>` links open without login, including on reload. Public views use the default read relays and any relay hints in the event link. Use the avatar menu to connect a NIP-07 signer when you want to follow, post, bookmark or zap; opening a public link as a guest does not prompt an installed signer. Remembered logins continue to reconnect as before. Missing content reports relay availability rather than requiring login. The main feed and personal pages continue to require login.

### Video playback

Clicking a note's **Play video** requests browser fullscreen and starts playback in the same user gesture. The player provides play/pause, seek and elapsed/total time, volume/mute, playback speed, fullscreen exit and **Open original**. Focus stays in the player and returns to the preview on close. With the player focused, Space/K toggles playback, left/right seeks five seconds, M toggles mute, F toggles fullscreen, and Escape exits fullscreen or closes the viewer. Native input/select/button keyboard behavior remains available; controls have touch-sized targets.

Fullscreen refusal leaves a usable in-page player and an explicit retry control. Safari's native video fullscreen is used when container fullscreen is unavailable; its native controls and device volume behavior apply. Browser codec support still determines playable formats: Canopy does not transcode or bypass unavailable/private hosts. Load/decode errors and long stalls offer Retry and Open original for another player. The production server explicitly permits HTTPS media in CSP (`media-src 'self' https:`); keep this directive when changing hosting headers.

The video browser tests run against `server.mjs` (including production CSP), decode a real MP4 and exercise controls, fullscreen/refusal and invalid-source recovery. `e2e/fixtures/playback.mp4` is a generated 12-second test pattern with a tone, created using:

```sh
ffmpeg -f lavfi -i testsrc2=size=160x90:rate=10 -f lavfi -i sine=frequency=440:sample_rate=44100 -t 12 -c:v libx264 -pix_fmt yuv420p -preset veryslow -crf 35 -c:a aac -b:a 32k -movflags +faststart e2e/fixtures/playback.mp4
```

### Published Blossom list

Settings separates local upload overrides (saved and backed up as before) from the public BUD-03 profile list. Load the published list, edit server URLs, move servers up/down, then choose **Publish profile list** and **Confirm publish**. The first server is preferred. Login, local save and reset never publish a profile list. Publishing updates profile defaults only when no local override exists.

Canopy publishes kind `10063`, ordered `server` tags and empty content through the account-bound NIP-07 signer (Amber NIP-55 on Android). Allow kind `10063` for the exact Canopy origin in browser signer policy when needed; no private key is requested. Existing non-server tags and extensions on retained server tags are preserved. HTTPS server URLs retain paths; credentials, query strings, fragments, duplicates and empty publication are rejected. Current [BUD-03](https://github.com/hzrd149/blossom/blob/master/buds/03.md) requires at least one server tag; Canopy supports up to eight.

Bounded parallel reads use available verified responses and require at least one usable relay EOSE. The editor shows completed/failed coverage and retains the newest verified cached or observed event, including events received before a relay times out. Partial absence means no list was found on responding relays, not global absence. Incomplete coverage or an unwitnessed cached list requires informed confirmation before publishing. Local servers can be copied into a new draft without publication. Newest timestamp wins, with lowest event ID breaking ties. A newer list discovered before or during signing requires reload/review; future-dated lists cannot be replaced until their timestamp. Uncertain reads never become an empty replacement. A relay ACK confirms acceptance by that relay, not global propagation. Failed or cancelled publication retains the open editor's changes; closing the editor discards its profile-list draft. Local overrides and their backup are independent.

## License

Canopy’s web and native Android source is available under the [MIT License](LICENSE). Bundled fonts and third-party dependencies retain their own licenses.

## Lightning wallet

Canopy keeps the last successful balance and up to 20 transaction summaries on the device. The wallet shows when each was updated while it refreshes. These display values cannot confirm payment. Check the connected wallet if a refresh fails.

Browser snapshots use AES-GCM with keys derived from the saved wallet connection and scoped to the account and view. They stay outside settings sync. Anyone with access to the browser’s saved connection and site storage could decrypt them. Removing or replacing the wallet clears its snapshots. Android uses the device Keystore.

Open the account menu and choose **Wallet** (`/wallet`). The page uses the signed-in account’s saved NWC connection. The home screen reads `get_balance`. **History** shows the latest 20 entries from `list_transactions`, including unpaid invoices. **Receive** shows the Lightning address QR returned by `get_info` (lud16). **Amount / Note** creates a whole-sat invoice via `make_invoice`, also available without an address. Copy its text, share on supported browsers, or show its QR. Check settlement in the connected wallet. **Send** opens a local camera scanner, with options for manual input, paste and QR images. Images stay on device. Camera access requires permission on a secure origin. **Send → Lightning address** accepts a name such as `alice@example.com` and an amount in whole sats. Review requests an HTTPS LNURL-pay invoice from the provider, verifies the amount, expiry and metadata hash, and shows the address and amount before payment. If the provider blocks browser requests (CORS) or requires a redirect, ask for an invoice. **Send → Invoice** accepts an unexpired, fixed whole-sat mainnet BOLT11 invoice, including a `lightning:` prefix. Review its amount, description when supplied, hash and expiry before confirming. Wallet fees and spending limits apply.

The wallet validates signatures and routes payments. Canopy checks the returned preimage against the payment hash before reporting success. The page blocks repeated attempts at the same payment hash in the current tab until reload, except for explicit denials. If the result is unknown, check wallet history before retrying. Canopy never resends automatically. Permissions are controlled by the wallet that issued the connection.
