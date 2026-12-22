# Changelog

## 0.4.6

Open photos and videos directly in a dark fullscreen viewer. Pinch around a detail to enlarge it beyond the original image bounds. Tap to reset or use Back to return to the note.

## 0.4.5

Pinch to zoom and drag to pan in the image viewer. Tap to reset. Press and hold a note image in the feed or viewer to copy it for pasting or save it to Photos.

## 0.4.4

Activity previews the verified note behind a reaction. Canopy keeps public notes and profiles on the device, resolves quotes and missing names while you read, and offers a retry when a lookup fails. Settings shows relay suggestions and an optional Primal lookup service, off by default.

## 0.4.3

Wallet balance and recent transactions stay visible while refreshing or offline. Each panel shows its last update time. Canopy encrypts these snapshots on the device and clears them when the wallet is removed or replaced.

## 0.4.2

Zap custom-domain Lightning addresses that use the same username on Alby. Canopy checks the payment details directly with Alby before signing and verifies the invoice against the signed zap.

## 0.4.1

The wallet now uses the Canopy mark, violet actions and lilac balances, and follows your display theme throughout sending, receiving and history.

## 0.4.0

A simpler Lightning wallet with a centred balance, separate history, QR-first receiving, optional invoice notes and camera-first sending. Type, paste or choose a QR image, then review before paying.

## 0.3.9

See total sats and your own contribution on notes. Tap the summary to see amounts by sender, with your row first. Wallet-confirmed zaps from this version stay visible locally even before a public receipt arrives.

## 0.3.8

Review zaps to Primal, YakiHonne, Minibits and ZEUS Pay when their invoices lack a matching zap request hash. Confirm the amount and Lightning address each time or cancel without paying.

## 0.3.7

Improve zap compatibility with Breez, Blitz, Cake, Nostrich, Club Orange and LNAddress. Show specific errors when an invoice omits the zap request hash or returns a different one.

## 0.3.6

Export or clear the last 50 zap attempts from Settings. See where a zap stopped without sharing wallet credentials, invoices, addresses, amounts or comments.

## 0.3.5

Scan a Lightning invoice from Send and review it before paying. Receive shows your connected wallet’s Lightning Address QR when available. Enter sats and tap Create invoice for an exact amount. History shows up to 20 recent wallet transactions. Swipe the bottom bar to see all tabs. The purple compose button floats above the feed and stays out of Wallet.

## 0.3.4

Fix Lightning Address payments to Wallet of Satoshi. Canopy checks the recipient in the invoice description before showing the payment review. Zap verification stays unchanged.

## 0.3.3

Pay a Lightning address from Wallet → Send. Enter a name and domain, choose an amount in sats and review the recipient and amount before confirming. Fixed invoices still work. Canopy checks the provider’s invoice against the requested amount and metadata. Zaps now verify the signed request and payment proof, with safeguards against duplicate attempts after an uncertain result.

## 0.3.2

Open Wallet from the bottom bar to check your balance, create a Lightning invoice with a QR code, or review and confirm a payment using the NWC connection saved on this device. Canopy checks payment proof before showing success and warns if the result is uncertain.

## 0.3.1

Choose Light or Dark under **Text and display → Appearance**. Canopy remembers the choice on this device. Web and Android source are available on GitHub under the MIT License.

## 0.3.0

Show replies switch above the home feed: turn it off to hide NIP-10 replies (marked, positional or to unknown notes) while keeping root posts and quotes. The choice is saved on this device for every account; replies stay in threads, profiles, search and activity. New look matching the website: deep navy with violet and restrained orange, bundled Geist and Geist Mono, a voxel Canopy launcher icon, and a bottom bar with an inline Post button. Text and display controls (text size, line spacing, Geist/System/Serif reading text) are saved on this device; touch targets stay at least 44dp at every size. Richer NIP-25 reactions: like, the standard dislike, any single emoji (flags, skin tones and joined sequences) and NIP-30 custom emoji from your kind 10030 list and its kind 30030 sets. Reaction counts and your own reactions come from relay data and refresh live; custom emoji images load only over HTTPS with a text fallback. Content warnings are covered until revealed, and accounts in your public NIP-51 mute list stay out of the feed and activity. App identity, signing certificate, account data, Amber signing, wallet, cache and Blossom list behaviour are unchanged.

## 0.2.3

Match the Android launcher and store icon to the three lime bamboo strokes inside Canopy. Adaptive icons use a full deep forest background, launcher-controlled masking, and a matching themed monochrome mark. Preserve the app identity, account data and settings.

## 0.2.2

Load and edit the published Blossom list when some relays are offline. Show incomplete coverage beside the editor, preserve the newest verified cached list, and require informed confirmation before publishing with uncertainty. All-offline reads remain retryable failures. Copy local servers into a new profile draft without changing the local override.

## 0.2.1

Read, edit, reorder and explicitly publish the public BUD-03 Blossom server list from Settings through Amber. Local upload overrides stay separate. Publication preserves unknown tags, checks newest account-bound relay state before and after approval, validates unique secure URLs and reports relay acknowledgement failures without losing edits.

## 0.2.0

Full Kotlin/Jetpack Compose Android interface with native Flow state, verified relay transport, SQLite cache/search, Android navigation/pickers/sharing, Coil/Media3 media, and account-bound Amber Activity Results. Replaces the historical bundled React host. Includes following feeds, profiles/edit/follow, notes/replies/quotes/mentions, reactions/reposts, saved/discovery views, notifications, encrypted wallet settings and NWC/external-wallet zaps. Website remains intact. NStack backup remains browser-only.

## 0.1.1

Bundle the interface fonts locally so the strict Android content policy permits offline startup. Version code 2 is the first validated public release.

## 0.1.0

First Android release: native host with bundled Canopy React UI, origin-scoped Amber NIP-55 intents, signed-event verification and NIP-44 transport. Includes public/Nostr deep links, system back, external wallet links, file selection and fullscreen media. Feeds, profiles, mentions, quotes, threads, search/cache, bookmarks and NWC use the shared web client. NStack backup remains available only in compatible browsers.
