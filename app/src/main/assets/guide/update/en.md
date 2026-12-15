<!-- release-version: 1.7.1.13 -->

## 1.7.1.13: Group red packets now take your own share count — missing out is the point

Group red packets match the real "total + shares" flow: the dialog gains a share-count field (group windows only, default 1, up to the member count). You decide how many shares to split the amount into — fewer than the member count is perfectly normal, and missing out is part of the fun. If the amount is too small to give every share at least 0.01, sending is blocked with a message (the previous per-member rule was wrong and is fixed: 0.88 for 3 shares in a 5-member group is fine). AI members grab one share each in reply order; whoever isn't named simply doesn't get one.

<!-- where -->
- WeChat → Chat window → "＋" → Red packet (group windows)

<!-- steps -->
1. Tap "＋" → "Red packet", enter the total and the share count (e.g. 1.00 split into 3) and send to the group.
2. "Grab red packet" actions in AI replies take one share each in order; unfinished packets stay up for later grabs.
3. The bubble shows "n/shares claimed"; tap it to see who got how much (best luck starred).

## The story can now handle red packets and transfers too

The story-side AI can now process pending WeChat red packets / transfers as well: whenever a red packet or transfer you sent is still unclaimed (its history line ends with "pending"), the story AI may handle it in the matching window's <wechat> block with an action line — [claim red packet] / [accept transfer] / [return transfer] in single chats, [grab red packet name1, name2…] in groups. Whether to claim is the AI's call based on the story and the relationship; leaving them hanging is fine. Who grabbed is decided by the claim list at the end of the packet line: members not on it never claim they did — they jeer, gripe about their luck, or push you to send another, in their own voices.

<!-- where -->
- Story chat → talk normally (AI handles WeChat red packets inside the reply)
- WeChat → Chat window (see the claims and the group's reactions)

<!-- steps -->
1. Send a group red packet (shares may be fewer than members) and go back to the story chat.
2. As the story moves, the AI may have members grab it: winners report amounts and thank you, losers jeer.
3. Back in the WeChat window, the "n/shares claimed" count and the claim list match the story.

## Claimed red packets now look different

Until a red packet is settled the envelope is bright orange-red; once it is done — the peer claimed your single-chat packet, you claimed theirs, or the group finished grabbing it — the whole bubble switches to washed-out paper tones, so opened and unopened are easy to tell apart. Single-chat packets still reveal the amount only after being claimed; group packets keep showing "n/shares claimed".

<!-- where -->
- WeChat → Chat window → red packet bubble

<!-- steps -->
1. Send (or receive) a red packet: the bubble is bright orange-red and says pending / n-m claimed.
2. After it settles, the same bubble turns pale paper-orange with its final wording (claimed / done / amount).
3. The in-window error notices from the last release (wallet not initialized, amount too small, insufficient balance) still apply.
