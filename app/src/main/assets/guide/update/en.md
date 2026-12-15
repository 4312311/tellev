<!-- release-version: 1.7.1.12 -->

## 1.7.1.12: Red packet / transfer errors now show inside the chat window

Before, when a red packet or transfer was blocked in a chat window (wallet not initialized, amount too small, insufficient balance), the notice was drawn on the layer beneath the window and looked like "tapped send, nothing happened". These notices now appear at the bottom of the message area inside the window; tap anywhere on one to dismiss. The wallet hint in the dialog now matches the actual behavior: an uninitialized wallet asks you to set it up first, and sending really is blocked. A group red packet too small to give everyone one share is rejected with a clear message instead of silently going out.

<!-- where -->
- WeChat → Chat window → "＋" → Red packet / Transfer

<!-- steps -->
1. When a red packet / transfer is blocked, the reason pops up at the bottom of the window (e.g. "wallet not initialized"); tap the notice to dismiss it.
2. With no wallet yet, open Me → Wallet → "AI initialize" first, then send red packets / transfers.
3. A group red packet needs at least 0.01 per member (e.g. 0.10 for a 10-member group); smaller amounts are blocked with a message.

## AI red packet grabbing and claims now follow better

Two prompt fixes for the model: the format example now demonstrates the "claim red packet / grab red packet" action lines directly — models learn from examples faster than from rules. When several group red packets are unfinished, a follow-up grab lands on the newest unfinished one (the old text said "most shares remaining", but the actual behavior was always the newest one; they now agree). The pending/claimed state segment at the end of red packet / transfer lines in the chat history is explained too, so the model no longer writes claim actions for packets that were already claimed.

<!-- where -->
- WeChat → Chat window → "Generate reply" (with a red packet / transfer pending)

<!-- steps -->
1. Send a group red packet: AI replies grab shares in order and react naturally; unfinished packets get follow-up grabs on the newest one.
2. In single chats, AI decides by the story whether to claim your red packet / accept your transfer; handled ones are not processed twice.
3. These are built-in prompt fixes and apply to existing chat windows automatically; only slots where you wrote your own preset keep their custom text.
