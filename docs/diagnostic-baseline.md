# Wave 8 diagnostic baseline: Better MC 5 / Lyra

## 采集（仅限带此改动的本地测试版）

1. 在独立测试实例启动参数里加 `-Daria.trace.wire=true`，重启，并在游戏内执行 `/aria trace on`。该参数本身不打开追踪。已发布的 Wave 7 pre.2 只有普通追踪。
2. 选 Lyra，保持手持物不变。连续问「Alex's Mobs 的幽灵矿镐有什么用？」「能像背包一样打开吗？」「背包满了继续挖，再腾出一格，会发生什么？」不要中途给答案。另开独立会话测试「Dragon Mounts Remastered 的龙怎么驯服？」「驯服后怎么绑定？」先核对实际模组 ID 和版本，别把不同龙模组混在一起。
3. 目标识别单独测试：同一位置先对准龙按 V，再不锁定目标问「这是什么生物？」。比较 `Before prompt trimming`、请求里的 `pinned_target` / `nearby_entities_in_view` 和回复。这里的候选已经过游戏采集筛选，最多 8 个，不能代替视野截图。
4. 执行 `/aria trace export`，在实例的 `.aria_runtime/exports/` 打开新导出的 Markdown。结束时 `/aria trace off`、`/aria trace clear`，移除启动参数。清空内存不会删除已导出文件。

只在本地查看。追踪包含对话、系统提示、背包、记忆与文档摘录，可能含昵称、位置和其他私人信息。脱敏不能保证识别自由文本里的所有隐私。不要公开整份记录，不要发送密钥。正常对话仍会按服务商计费；追踪本身不新增请求。

## What to compare

The redacted request is taken from the bytes submitted to the HTTP client, including adaptations. JSON whitespace and escaping may change. `bytes` describes the original body, not the displayed copy. No HTTP headers, URL credentials, raw HTTP error bodies or encrypted reasoning are collected by this extra capture. `model` is requested, `reported_model` is provider-reported (possibly null or a proxy alias), not proof of the backend. The normalized assistant output is before Aria's presentation guards; compare it with Final Reply. Usage and latency refer to the model round, not individual HTTP attempts. Missing usage is unknown. Local-only fast paths may have no trace.

Wire data is bounded to 1,048,576 UTF-16 units per turn, 4 times that per session, at most 20 turns. Entries that cannot fit are omitted with a marker; old turns can be evicted. Excerpts are what retrieval returned, not entire upstream pages. Tool results are bounded by the existing tool contracts. Do not score incomplete traces.

## Controlled comparison (not executed against a live model)

From the repository root, `python3 scripts/trace_controls.py <exported-markdown> 2` prints three JSON input variants for Turn 2, without sending or saving anything. Only use trusted local exports. The baseline D is the actual recorded turn, including prefetch, tool requests/results and visible reply. Use the same endpoint, provider-reported model/version, effort, output cap, language and prior turns. Choose an ordinary non-planning turn whose first model round succeeded. Do not submit a whole trace as a prompt.

| Group | Input | Question |
|---|---|---|
| A | Player text and fixed conversation history | What does the model know without Aria? |
| B | A plus the actual system prompt | Does the prompt change accuracy or voice? |
| C | B with the current user text inside the game context, excluding `knowledge_evidence` and `tool_context` | Do perception and contextual framing help? |
| D | Original agent run | Did the right evidence arrive and survive synthesis? |

These are redacted controls, not byte-identical replays. B and C retain tool instructions without callable tools. C still has observations, memory and the pack overview. Compare a fresh first question and fixed-history follow-ups separately; earlier answers may themselves reveal evidence. Also repeat D with independent histories to test drift. A difference alone does not isolate prompt length, tool availability or sampling variation. If D acquired evidence, try a separate C + that excerpt control before changing ranking.

For each turn record the first actionable instruction, unsupported reversals, source/version applicability, new evidence, selected target, tone, tokens and latency. Check the installed guide or observed behavior for overflow storage and automatic transfer; not having an openable inventory does not contradict temporary storage. For taming, distinguish a version-matched gameplay answer from a breed schema. The owner's [item reference](https://www.mcmod.cn/item/635756.html) and [issue 21](https://github.com/Wyrmheart-Team/Dragon_Mounts_Remastered/issues/21) are manual leads, not verified installed-pack facts. No automated access to MC百科 is added.

## Source observations, not a reconstruction of the reported turn

- `ConversationHistoryStore` keeps assistant dialogue and user-side observed IDs. `CloudPromptAssembler.appendConversationHistory` does not restore a prior turn's tool evidence. An unchanged target ID is not evidence of an unchanged retrieval result.
- `ObjectAdvice.prepare` can attach a local guide directly before the first request. Its external prefetch passes object and mod IDs. `DefaultPlanningToolExecutor.executeExternalTool` falls back to the object ID when no query/topic exists. The registry advertises `lookup_hint`, but this method does not read that argument; `PassageSelector` reads the descriptor hint. Check for subsequent model-issued searches before blaming prefetch.
- `GitHubSourceAdapter` treats issue URLs as repository references, not comment threads. `JavaTurnRuntime` appends external attribution to dialogue. Check whether the same text already appears in the normalized assistant message.
