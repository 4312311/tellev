package app.tellev.core.media

/**
 * Shared helpers for the media prompt pipeline. Ported from the media-auto-generation
 * SillyTavern extension; function names and behavior mirror the JS originals
 * (index.js) so the two implementations stay diffable.
 */
object MediaPromptPipeline {

    /**
     * JS `simpleHash` (DJB2 variant): `hash = (hash * 33) ^ charCode`, then `>>> 0` as hex.
     * JS `^` coerces to int32 and `charCodeAt` yields UTF-16 code units, both of which map
     * exactly onto Kotlin `Int` math and `Char.code`.
     */
    fun simpleHash(str: String): String {
        var hash = 5381
        for (c in str) {
            hash = (hash * 33) xor c.code
        }
        return (hash.toLong() and 0xFFFFFFFFL).toString(16)
    }

    /** trim → collapse whitespace → lowercase (plugin `normalizePrompt`). */
    fun normalizePrompt(str: String): String =
        str.trim().replace(Regex("""\s+"""), " ").lowercase()

    fun promptHash(normalizedPrompt: String): String = simpleHash(normalizedPrompt)

    /**
     * Inject fixed character tags: each map entry whose `name` appears in the prompt
     * (word-bounded, case-insensitive) is rewritten to `Name, tags`, preserving the
     * original casing. Returns the modified prompt and whether anything was injected.
     * Plugin `injectCharacterTags` (index.js L520).
     */
    fun injectCharacterTags(prompt: String, characterTags: Map<String, String>): CharacterTagResult {
        var modified = prompt
        var injected = false
        for ((name, tags) in characterTags) {
            val n = name.trim()
            val t = tags.trim()
            if (n.isEmpty() || t.isEmpty()) continue
            val pattern = Regex("""\b${Regex.escape(n)}\b""", RegexOption.IGNORE_CASE)
            if (pattern.containsMatchIn(modified)) {
                // Literal replacement, never interpret `$` groups from user data.
                modified = pattern.replace(modified) { match -> "${match.value}, $t" }
                injected = true
            }
        }
        return CharacterTagResult(modified, injected)
    }

    data class CharacterTagResult(val modifiedPrompt: String, val injected: Boolean)
}
