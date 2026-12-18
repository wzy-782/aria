# Team F — Wave 2 Fix Round Live Acceptance Log (`4a–4f`)

- **Run Number**: `Run #1 of 3` (passed 100% on Run #1; no additional runs executed)
- **Observed Window (UTC)**: `2026-12-18T07:03:51.335Z` – `2026-12-18T07:03:57.963Z` (`6.63 s` total across all 6 cases + cache replay)
- **Runner**: `ExternalKnowledgeLiveSmokeTest#liveAcceptanceSuite4aThrough4f` via production `RouteBExternalKnowledgeService.createWithTransport(settings, loggingPinnedTlsTransport, DnsResolver.SYSTEM, diskCache, Clock.systemUTC(), 6_000L, 250L)` wrapping `PinnedTlsHttpTransport` + `@TempDir` `ExternalKnowledgeDiskCache` (MC `1.21.1`, loader `neoforge`)
- **Command Executed**:
  ```bash
  cd /home/wangziyi_google_com/F-Search/wave2/mod && \
    env -u ARIA_LLM_API_KEY JAVA_HOME=/home/wangziyi_google_com/aria/.tools/jdk-21 \
    JAVA_TOOL_OPTIONS="-Daria.externalKnowledge.liveSmoke=true" \
    ./gradlew test --tests '*ExternalKnowledgeLiveSmokeTest' --rerun --no-daemon --info
  ```
- **Politeness & Safety Telemetry**: `28` total wire requests on Pass 1 (`4a–4e`), **`0` wire requests on Pass 2 (`4f`)**; max `<= 7` requests to any single host (`<= 10`/host cap); `0` HTTP `429` responses; `0` Cloudflare/anti-bot challenges; `0` requests to denylisted `curseforge.com`; `0` requests to `api.php`; `0` `robots.txt` bypasses.

---

## 1. Acceptance Cases Summary (`4a–4f`)

| Case | Operation & Query | Status | `fromCache` | Elapsed (ms) | Returned Title & URL | Pass Criteria Check |
|---|---|---|---:|---:|---|---|
| **4a** | `SEARCH_GAMEPLAY_KNOWLEDGE` — `"redstone comparator"` (no descriptor) | `OK` | `false` | `517` | `Redstone Comparator – Minecraft Wiki`<br>`https://minecraft.wiki/w/Redstone_Comparator` | **PASS**: exact URL, excerpt contains `"signal"`, zero `{`, zero `"Jump to"` |
| **4b** | `SEARCH_GAMEPLAY_KNOWLEDGE` — `"红石比较器"` (no descriptor) | `OK` | `false` | `516` | `红石比较器 - Minecraft Wiki`<br>`https://zh.minecraft.wiki/w/%E7%BA%A2%E7%9F%B3%E6%AF%94%E8%BE%83%E5%99%A8` | **PASS**: `zh.minecraft.wiki`, excerpt contains `"红石比较器"` |
| **4c** | `LOOKUP_MOD_DOCUMENTATION` — `"Digital Miner how to use"` (`mekanism:digital_miner`, `Mekanism 10.7.19`) | `OK` | `false` | `2321` | `Digital Miner - Official Mekanism Wiki`<br>`https://wiki.aidancbrady.com/wiki/Digital_Miner` | **PASS**: first source ends with `/wiki/Digital_Miner`, excerpt contains `"Digital Miner"` (`Usage:` section); unrelated `docs/Development.md` skipped (`0` hits) |
| **4d** | `LOOKUP_MOD_DOCUMENTATION` — `"Cooking Pot how to cook"` (`farmersdelight:cooking_pot`, `Farmer's Delight 1.3.4`) | `OK` | `false` | `1765` | `Cooking Pot · vectorwing/FarmersDelight Wiki · GitHub`<br>`https://github.com/vectorwing/FarmersDelight/wiki/Cooking-Pot` | **PASS**: excerpt contains `"Cooking Pot"` (`Cooking:` section) |
| **4e** | `LOOKUP_MOD_DOCUMENTATION` — `"Mechanical Press usage"` (`create:mechanical_press`, `Create 6.0.10`, declared `curseforge.com` + GitHub issues) | `NO_RESULTS` (`no_relevant_document`) | `false` | `1488` | _(none — off-topic landing/README/SPA pages dropped by B3 relevance gate; `curseforge.com` pre-filtered with 0 hits)_ | **PASS**: honest `NO_RESULTS` (`no_relevant_document`) |
| **4f** | Immediate replay of `4a–4e` | Identical (`OK`, `OK`, `OK`, `OK`, `NO_RESULTS`) | `true` (all 5) | `0` each | Identical titles, URLs, docIds, and excerpts for all 5 cases | **PASS**: **`0` wire requests** on Pass 2 (`pass2Delta=0`), exact document equality |

---

## 2. Complete Wire HTTP Request Log (`28` requests total; Pass 1 = `28`, Pass 2 = `0`)

| # | Case | URL | HTTP Status | Bytes | Elapsed (ms) | Content-Type |
|---:|---|---|---:|---:|---:|---|
| 1 | 4a | `https://minecraft.wiki/robots.txt` | `200` | `4,150` | `202` | `text/plain; charset=utf-8` |
| 2 | 4a | `https://minecraft.wiki/w/Redstone_Comparator` | `200` | `664,968` | `121` | `text/html; charset=UTF-8` |
| 3 | 4b | `https://zh.minecraft.wiki/robots.txt` | `200` | `4,536` | `227` | `text/plain; charset=utf-8` |
| 4 | 4b | `https://zh.minecraft.wiki/w/%E7%BA%A2%E7%9F%B3%E6%AF%94%E8%BE%83%E5%99%A8` | `200` | `702,358` | `144` | `text/html; charset=UTF-8` |
| 5 | 4c | `https://api.modrinth.com/v2/project/mekanism` | `200` | `5,769` | `67` | `application/json` |
| 6 | 4c | `https://wiki.aidancbrady.com/robots.txt` | `200` | `1,277` | `190` | `text/plain` |
| 7 | 4c | `https://wiki.aidancbrady.com/wiki/Digital_Miner` | `200` | `180,057` | `261` | `text/html; charset=UTF-8` |
| 8 | 4c | `https://api.github.com/repos/mekanism/Mekanism/contents/docs` | `200` | `1,576` | `195` | `application/json; charset=utf-8` |
| 9 | 4c | `https://api.github.com/repos/mekanism/Mekanism/readme` | `200` | `5,158` | `188` | `application/vnd.github.raw+json; charset=utf-8` |
| 10 | 4c | `https://github.com/robots.txt` | `200` | `30,190` | `114` | `text/plain` |
| 11 | 4c | `https://github.com/mekanism/Mekanism/wiki` | `200` | `151,685` | `277` | `text/html; charset=utf-8` |
| 12 | 4c | `https://aidancbrady.com/robots.txt` | `404` | `13,861` | `89` | `text/html; charset=utf-8` |
| 13 | 4c | `https://aidancbrady.com/mekanism/` | `308` | `9` | `84` | _(redirect)_ |
| 14 | 4c | `https://aidancbrady.com/mekanism` | `404` | `13,861` | `85` | `text/html; charset=utf-8` |
| 15 | 4d | `https://api.modrinth.com/v2/project/farmersdelight` | `404` | `0` | `72` | _(empty)_ |
| 16 | 4d | `https://api.modrinth.com/v2/search?query=Farmer%27s%20Delight&facets=%5B%5B%22project_type%3Amod%22%5D%5D&limit=5` | `200` | `7,776` | `78` | `application/json` |
| 17 | 4d | `https://api.modrinth.com/v2/project/R2OftAxM` | `200` | `6,374` | `72` | `application/json` |
| 18 | 4d | `https://github.com/vectorwing/FarmersDelight/wiki` | `200` | `218,968` | `382` | `text/html; charset=utf-8` |
| 19 | 4d | `https://github.com/vectorwing/FarmersDelight/wiki/Cooking-Pot` | `200` | `213,953` | `335` | `text/html; charset=utf-8` |
| 20 | 4d | `https://api.github.com/repos/vectorwing/FarmersDelight/contents/docs` | `404` | `127` | `154` | `application/json; charset=utf-8` |
| 21 | 4d | `https://api.github.com/repos/vectorwing/FarmersDelight/readme` | `200` | `1,474` | `193` | `application/vnd.github.raw+json; charset=utf-8` |
| 22 | 4e | `https://api.modrinth.com/v2/project/create` | `200` | `7,966` | `69` | `application/json` |
| 23 | 4e | `https://wiki.createmod.net/robots.txt` | `404` | `10,742` | `43` | `text/html; charset=utf-8` |
| 24 | 4e | `https://wiki.createmod.net/wiki/Mechanical_Press` | `404` | `10,742` | `67` | `text/html; charset=utf-8` |
| 25 | 4e | `https://wiki.createmod.net` | `200` | `18,471` | `57` | `text/html; charset=utf-8` |
| 26 | 4e | `https://api.github.com/repos/Creators-of-Create/Create/contents/docs` | `404` | `127` | `125` | `application/json; charset=utf-8` |
| 27 | 4e | `https://api.github.com/repos/Creators-of-Create/Create/readme` | `200` | `2,325` | `175` | `application/vnd.github.raw+json; charset=utf-8` |
| 28 | 4e | `https://github.com/Creators-of-Create/Create/wiki` | `200` | `539,342` | `374` | `text/html; charset=utf-8` |

*(Pass 2 `4f`: `0` wire requests across all 5 replayed cases.)*

---

## 3. Returned Documents (Titles, URLs, Metadata & Excerpts)

### Case 4a — `"redstone comparator"` (`OK`, `fromCache=false` -> `4f`: `fromCache=true`)
- **docId**: `ext-doc-6283f139`
- **Source**: `Minecraft Wiki`
- **Title**: `Redstone Comparator – Minecraft Wiki`
- **URL**: `https://minecraft.wiki/w/Redstone_Comparator`
- **Versions / Mismatch**: `modVersion=""`, `minecraftVersion=""`, `versionMismatchPossible=false`
- **Excerpt (`718` chars)**:
  ```text
  A redstone comparator[JE only] or comparator[BE only] is a block that can compare the strength of two different redstone signals or subtract one from the other. It can also read the fullness of containers and the state of a few selected blocks.
  Breaking: A redstone comparator can be broken instantly with any tool, or by hand, and drops itself as an item.
  Breaking time (secs)
  - incorrect tool, drops nothing
  - correct tool, drops nothing or something other than the block itself
  - correct tool, drops the block itself
  - italicized can be instant mined
  A redstone comparator is removed and dropped as an item if:
  - its attachment block is moved, removed, or destroyed;
  - water flows into its space;[Java Edition only]
  ```

### Case 4b — `"红石比较器"` (`OK`, `fromCache=false` -> `4f`: `fromCache=true`)
- **docId**: `ext-doc-7401d163`
- **Source**: `Minecraft Wiki (zh)`
- **Title**: `红石比较器 - Minecraft Wiki`
- **URL**: `https://zh.minecraft.wiki/w/%E7%BA%A2%E7%9F%B3%E6%AF%94%E8%BE%83%E5%99%A8`
- **Versions / Mismatch**: `modVersion=""`, `minecraftVersion=""`, `versionMismatchPossible=false`
- **Excerpt (`743` chars)**:
  ```text
  红石比较器（Redstone Comparator）是一种在红石电路中用于保持、比较、作差红石信号以及检测特定数据值（主要是容器装载量）的红石元件方块。
  自然生成: 红石比较器会自然生成于远古城市中心的地下室中。
  正在加载互动小工具。如果加载失败，请您刷新本页面并检查JavaScript是否已启用。
  - ↑ 忽略其他影响因素而计算出的挖掘时间，单位：秒。更多信息详见挖掘 挖掘速度。
  用途: 红石比较器可放置在任何上表面边缘完整的方块（包括上半台阶、倒置楼梯和漏斗）上。在基岩版中，还可以放置在墙、栅栏、竖直的末地烛、竖直的避雷针和饰纹陶罐等方块上。
  - 附着方块移动、移除、被破坏或变为无法提供支撑的状态；
  - 有活塞或黏性活塞推动它或将方块推入其位置。
  若熔岩流过其位置，红石比较器会被破坏但不会掉落。
  红石比较器具有三个输入输出端口：输出端、主输入端、侧输入端（被分为左、右两个侧输入端，计算时取两个侧输入端中的最大值）。放下比较器时，比较器的主输入端朝向玩家，上表面的三角指向输出端，两侧则为侧输入端。比较器上表面后端有两根小红石火把，上表面前端则只有一根。当比较器输出信号时，后侧的小红石火把会变亮，三角也会变红。前端火把的状态可以由使用键切换：
  - 关闭、熄灭（使比较器处于“比较模式”）；
  - 打开、亮起（使比较器处于“作差模式”）。
  红石比较器具有四种朝向，取决于玩家放置时的方向。红石比较器被放置时，其主输入端会朝向玩家。
  红石比较器只会从主输入端和侧输入端接受信号。其中，侧输入端只接受部分信号：
  - 在Java版中，红石比较器的侧输入端只接受来自红石块、红石线或能强充能红石比较器的方块（即红石中继器、其他红石比较器、侦测器、底部朝着红石比较器侧面的避雷针等）。
  ```

### Case 4c — `"Digital Miner how to use"` (`OK`, `fromCache=false` -> `4f`: `fromCache=true`)
- **docId**: `ext-doc-21c7e567`
- **Source**: `Official Wiki (wiki.aidancbrady.com)`
- **Title**: `Digital Miner - Official Mekanism Wiki`
- **URL**: `https://wiki.aidancbrady.com/wiki/Digital_Miner`
- **Versions / Mismatch**: `modVersion=""`, `minecraftVersion=""`, `versionMismatchPossible=false`
- **Excerpt (`560` chars)**:
  ```text
  Usage: It is not recommended to use the digital miner to break items of high importance (machinery/altars) without first testing what effects it can cause (worst case being the item breaks without it dropping and not appearing in the Digital Miner's inventory). If you are unsure of anything, try testing the desired item/block first (ores should always be safe to mine).
  Even though it can bypass obstacles (e.g. warded zones from Thaumcraft, shielded areas from RFTools etc.) by directly accessing the block, it cannot break unharvestable blocks or redstone.
  ```

### Case 4d — `"Cooking Pot how to cook"` (`OK`, `fromCache=false` -> `4f`: `fromCache=true`)
- **docId**: `ext-doc-0cefd9a0`
- **Source**: `GitHub Wiki (vectorwing/FarmersDelight)`
- **Title**: `Cooking Pot · vectorwing/FarmersDelight Wiki · GitHub`
- **URL**: `https://github.com/vectorwing/FarmersDelight/wiki/Cooking-Pot`
- **Versions / Mismatch**: `modVersion=""`, `minecraftVersion=""`, `versionMismatchPossible=false`
- **Excerpt (`477` chars)**:
  ```text
  Cooking: The Cooking Pot has an interface similar to a Crafting Table, with a few key differences. It has six (6) slots to add ingredients, and one (1) slot to add containers. Prepared meals will appear into the pot-shaped slot, where they're stored until a suitable container is inserted, taking one serving from the pot. If the prepared meal lacks a container, it will drop straight to output.
  You can see which container the meal is served on by hovering the cursor over it.
  ```

### Case 4e — `"Mechanical Press usage"` (`NO_RESULTS`, `fromCache=false` -> `4f`: `fromCache=true`)
- **Status**: `NO_RESULTS` (`detailMessage="no_relevant_document"`)
- **Documents**: `[]` (`curseforge.com` pre-filtered with `0` hits; `wiki.createmod.net/wiki/Mechanical_Press` returned `404`; `wiki.createmod.net` JS SPA landing page, GitHub README, and GitHub Wiki landing contained no dedicated Mechanical Press content and were cleanly dropped by the B3 relevance gate; negative-cached cleanly for `4f`).

---

## 4. Observed `robots.txt` Directives (Dumped from Disk Cache — `0` Extra Requests)

- **`minecraft.wiki` (`4,150` chars) & `zh.minecraft.wiki` (`4,536` chars)**:
  - Under `User-Agent: *`: disallows `/*api.php`, `/*rest_v1/`, `/*rest.php/`, `/*?action=`, `/*?search=`, `/*?diff=`, `/*?oldid=`, `/*?curid=`, `/*?printable=`, `/w/File:`, `/w/User:`, `/w/Special:`, `/w/Bucket:`, `/w/Bucket_talk:`, `/cdn-cgi/`, `/hp/`, `/cors/`, `/geoip$`, `/tags/`. **Permits** direct `/w/<Article_Title>` article pages.
  - Under `### AI bots ###`: explicitly disallows `/` for 28 named AI crawlers/bots (`GPTBot`, `CCBot`, `Google-Extended`, `yacybot`, `meta-externalagent`, `meta-webindexer`, `ClaudeBot`, `Claude-SearchBot`, `AI2Bot`, `OAI-SearchBot`, `thetradedesk`, `carbon-umbrella-bot`, `PerplexityBot`, `Bytespider`, `TerraCotta`, `SiteSucker`, `Applebot`, `Brightbot`, `Aranet`, `SleepBot`, `SERankingBacklinksBot`, `AmazonProductDiscoveryBot`, `Dragonfly`, `YouBot`, `CorsairBot`, `NavCrawl`, `KeenableBot`, `AionBot`), plus 14 SEO bots (`AhrefsBot`, `DotBot`, `Mauibot`, `MJ12bot`, `PetalBot`, `SemrushBot`, `DataForSeoBot`, `Neevabot`, `MegaIndex`, `Seekport`, `Barkrowler`, `ImagesiftBot`, `BLEXBot`, `SenutoBot`).
  - License header comment: `# If you are using content from our site, ensure that you are following the terms of our license (usually a Creative Commons license).` (`https://meta.weirdgloop.org/w/Meta:Copyrights`).
- **`wiki.aidancbrady.com` (`1,277` chars)**:
  - Under `User-agent: *`: explicitly declares `Allow: /wiki/`, `Disallow: /w/api.php`, `Disallow: /w/rest.php`, `Disallow: /wiki/Special:`, `Disallow: /*action=edit`, `Disallow: /*action=history`, `Disallow: /*search=`, `Disallow: /*diff=`, `Disallow: /*oldid=`, etc. (Directly validates B2's decision to delete `api.php` and use direct `/wiki/<Title>` HTML pages!)
- **`github.com` (`30,190` chars, `921` lines)**:
  - Lists 16 user-agent sections including AI bots (`GPTBot`, `OAI-SearchBot`, `ChatGPT-User`, `ClaudeBot`, `Claude-SearchBot`, `Claude-User`, `PerplexityBot`, `Perplexity-User`, `Bytespider`) and `*` rules permitting public `/<owner>/<repo>/wiki` pages while disallowing `/*/wiki/_*` / search / commits / raw archive endpoints.
- **`aidancbrady.com` & `wiki.createmod.net`**:
  - `GET /robots.txt` returned `404` -> cached as empty (`ALLOW_ALL` per RFC 9309 §2.3.1.3).
