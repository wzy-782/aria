# Standalone Path A Java PoC (`scratch/probe`)

Pure-Java 21 standalone PoC verifying Path A (`RecipeManager` + `isSpecial()`/`CustomRecipe` gate fix + `Recipe.CODEC` structured schema extraction + soft `OptionalModAdapter` fallback + `ResourceManager` reload provenance) against real NeoForge `21.1.268` / Minecraft `1.21.1` runtime classes.

## Run Command (Zero writes to `~/.gradle` or `/home/wangziyi_google_com/aria/`)

```bash
bash /home/wangziyi_google_com/B-Compatibility/scratch/probe/build.sh
```

## Offline Boundary Notes
- Compiles and runs directly via Temurin JDK `21.0.13.1` (`/home/wangziyi_google_com/aria/.tools/jdk-21`) and `junit-platform-launcher:1.10.3` against read-only cached NeoForge `21.1.268` / MC `1.21.1` JARs in `/home/wangziyi_google_com/.gradle/caches/`.
- Because FML `@Mod` loading (`Create`, `Mekanism`) does not run outside `runGameTestServer` / live client, `ProbeTestFixtures` registers offline test `RecipeSerializer`s matching the exact verified Create `ProcessingRecipeParams` and Mekanism `MekanismRecipeSerializer.itemChemicalToItem` codecs, loads verbatim JSONs from `fixtures/`, and tests `OptionalModAdapter.detectAvailability(...)` directly against the real mod JARs via isolated `URLClassLoader`.
- Machine-readable outputs are emitted under `build/reports/`.
