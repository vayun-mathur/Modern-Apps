package com.vayunmathur.openassistant.domain

/**
 * The fixed system header as the model sees it, in isolation: the string
 * `MamlChatEngine.seedPrefix` hands to `Gemma4Handle.loadPrefix` and the
 * string `scripts/ml/bake_gemma4_prefix` is baked from.
 *
 * One builder for both, so the baked `gemma4_prefix.kv` cannot drift from
 * the runtime header by a stray newline: `PromptBudgetTest` pins the
 * checked-in `scripts/ml/gemma4_prefix.txt` to exactly this output for the
 * default system prompt, and a mismatch there means the KV must be rebaked
 * before the change ships (the runtime digest check would otherwise reject
 * the cache on every device and silently re-prefill the header per cold
 * start).
 */
fun prefixHeader(system: String, declaredTools: String): String =
    "<bos><|turn>system\n$system$declaredTools<turn|>\n"
