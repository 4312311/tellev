<!-- release-version: 1.7.1.11 -->

## 1.7.1.11: WeChat "＋" panel: red packets, transfers and AI compose

The "＋" in a chat window now sends red packets and transfers, and gains "AI compose": write one instruction and AI writes the messages you send — text, selfie pictures, red packets, transfers, voice, location and quotes all work. Composed messages go out immediately, can be edited or deleted with a long-press, and you still tap "Generate reply" afterwards to get a response. Red packets you send in a group are split WeChat-style into lucky shares; peers grab them in reply order, and tapping your own red packet bubble shows who got how much (best luck starred).

<!-- where -->
- WeChat → Chat window → input bar "＋" → Red packet / Transfer / AI compose

<!-- steps -->
1. Tap "＋" and pick "Red packet" or "Transfer", enter an amount (and a greeting for red packets) to send at once; a group transfer asks for a recipient.
2. Tap "AI compose" and write an instruction (e.g. "send a proof selfie and reply with something fitting"); pictures are generated only when the instruction asks for one. Results appear on your side directly.
3. After a group red packet is out, "grab red packet" actions in peers' replies take shares in order; tap your own red packet bubble for the claim details.

## WeChat wallet: balance, total assets and transactions

The "Me" tab gains a wallet: AI reads your persona, the story and the red packets / transfers already in your chats to open the books — balance, total assets, debt and a one-line summary. Every red packet and transfer after that is booked automatically: income in green, spending in black, pending and returned items grey and uncounted. Deleting messages or re-dating story floors updates the books too. Sending without enough balance is blocked, and in "AI compose" an over-budget red packet or transfer is dropped while the rest goes out.

<!-- where -->
- WeChat → Me → Wallet

<!-- steps -->
1. On first entry tap "AI initialize" to open the books; "Re-initialize" later replaces the profile while keeping records after it.
2. Tap the balance / total assets / debt figures to edit them by hand: editing balance rebases it, later income and spending still apply.
3. Transactions list every entry newest-first together with the pre-wallet history, live with your chats.

## Crush progress and AI contact avatars

Contacts gain "Crush progress": AI reads your chats (including groups they are in), moments footprints, story floors and world books to grade trust, affection, intimacy and devotion, and builds a timeline of firsts and turning points. Analyze on demand or let every N new story floors re-run analyzed contacts; context preview and an analysis log are included. Contact avatars can be AI-generated too: batch prompt writing from their personas, automatic cropping, a per-contact appearance prompt on the profile page, and pose rotation across regenerations.

<!-- where -->
- WeChat → Chat window ⋯ → Crush progress (single chats); Contacts → Crush overview
- WeChat → Me → AI contacts / AI avatars; Contact profile → Avatar → AI generate

<!-- steps -->
1. Open "Crush progress" from a single chat's ⋯ menu and tap "Start analysis"; the log sits at the page bottom, and the ⋯ menu offers context preview, clear and re-run.
2. The overview page's ⋯ opens settings: auto mode (re-run every N floors), per-source message limits, analysis temperature and milestone full-replace.
3. "AI avatars" on the Me page generates for the contacts you tick; single avatars are generated from the profile page's avatar section.

## WeChat time write-back and in-app updates

Two new paths for WeChat time: setting the time by hand writes the time tag back onto the newest story floor, so the next turn continues from it, and the time bar gains "AI time" which infers a time from world books, the character card and the floors and writes it back the same way — adjust by hand if it misses. In-app update checks now point at this repository's Releases (4312311/tellev); they used to query the upstream repository, which never had your builds. From now on, publishing a release here brings the in-app update prompt and download to your phone.

<!-- where -->
- WeChat → top-bar clock / time banner "Set time manually" and "AI time"
- Settings → About → Check for updates

<!-- steps -->
1. Tap the top-bar clock or the banner to set the time; on success the story floor's time tag is rewritten and the phone re-dates its messages.
2. Tap "AI time" on the time bar to infer a time; adjust manually when it is off.
3. "Settings → About" offers manual update checks any time; with auto-check on, the app quietly queries once per launch.
