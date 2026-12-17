<!-- release-version: 1.7.1.15 -->

## 1.7.1.15: Reasoning fix: presets that wrap the reply (think_nya) now split correctly

Fixes reasoning not being detected under some presets: Meowssiah-style presets have the model wrap the whole reply in its own tag (such as `<soliumbra_reply>`), so `<think_nya>` never sits at the start of the message and the previous matcher missed it, mixing the reasoning into the body. As long as each wrapper tag occupies its own line, the reasoning splits as usual. An unclosed tag still leaves everything in the body (matching ST); adding the closing tag manually and saving re-splits automatically, nothing else needed.

<!-- where -->
- Any character floor in the chat page (including hand-edited floors)

<!-- steps -->
1. Generated replies show the reasoning in the collapsed area and the body separately.
2. If an older floor has the reasoning mixed into the body, long-press the floor, choose "Edit", add the closing tag (such as `</think_nya>`) in the text and save — it is re-detected automatically.

## 1.7.1.14: WeChat context injection gets its own settings page; per-window history is now adjustable

WeChat → Me → Settings gains a "WeChat context injection" page that gathers every "how much goes into the context" knob in one place. The chat-history message count shared by WeChat replies and AI ghostwriting is adjustable for the first time: the default rises from 40 to 200 (old archives upgrade to the new default automatically; archives you changed yourself stay untouched), for private and group chats alike. Lower it to save tokens or raise it to remember more.

<!-- where -->
- WeChat → Me → Settings → WeChat context injection

<!-- steps -->
1. Open Me → Settings → WeChat context injection and set the count under "Chat windows" (1-2000).
2. The "Prompt settings" page now holds only the prompts, the content tier and the avatar prompt format; every injection count moved to the "WeChat context injection" page.
3. The story-side counts (200 messages per window, 10 moments posts) live on the same page, with a token estimate and budget warning.

## Moments now carry recent chat history

Moments refresh and interactions now include each window's recent messages: when the AI posts, likes or comments it knows what you just said on WeChat, so the feed tracks the story. The injection is filtered by time first — messages within 1 day of the phone's current time by default — then capped per window (100 newest by default). Adjust the range on the "WeChat context injection" page with a wheel: 0-30 days plus 0-23 hours, with "Unlimited" as the first option (the hours column grays out when you pick it).

<!-- where -->
- WeChat → Me → Settings → WeChat context injection → Moments
- WeChat → Discover → Moments → pull to refresh / interactions

<!-- steps -->
1. Tap "Chat record time range" and pick days and hours on the wheel; "Unlimited" keeps only the per-window cap.
2. "Messages per window" caps what a single window contributes (1-2000).
3. Pull to refresh afterwards: the AI's posts and interactions draw on what you just talked about.

## A leaner prompt settings page

The "Prompt settings" page no longer mixes in injection counts: the nine prompt slots, the content tier and the avatar prompt format stay where they were, while the story and moments injection counts — with their token estimate — moved to the new "WeChat context injection" page. Prompts and amounts each have a home of their own.

<!-- where -->
- WeChat → Me → Settings → WeChat context injection / Prompt settings

<!-- steps -->
1. Compare the two pages in Settings: "Prompt settings" decides what is said, "WeChat context injection" decides how much is carried.
2. The two inputs that used to sit at the bottom of the prompt page now live under the "WeChat → story" group on the "WeChat context injection" page.
