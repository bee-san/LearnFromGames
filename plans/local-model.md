# A model on the device, beside OpenRouter and ML Kit

Status: explored on 2026-12-12, nothing built. Desktop measurements only; the Thor numbers in step 1 decide whether this goes ahead. Written 2026-12-12.

## Goal

Someone with no key, or no internet, gets translations that are much better than ML Kit's: with the lines before, the speaker kept, and the tone kept. They download one model in Settings › Translation and LFG uses it from then on.

## What it is for, and what it is not

Every AI feature was tried with LFG's own prompts (below, "The other features"). In short:

- **Translate, yes.** A line, the card's SentenceTranslation, and "Every line".
- **Recap, later, in the background.** Gemma 4 E2B wrote a right and well-formed recap of 150 lines. It cannot take LFG's 2,000-line pieces on a phone.
- **Nuance tile, perhaps.** Both Gemmas described the tone well.
- **Explain, Grammar, Readings, Scene, Next and Ask, no.** They stay with OpenRouter and keep saying they need a key. A small model got the line's meaning backwards in Explain and missed words in Readings: for a learner that is worse than no answer. Ask needs the web.

## Is there something native first?

The platform's own answer is Gemini Nano (AICore, ML Kit's GenAI Prompt API). Its device list is Pixels and some Samsung, Xiaomi and vivo phones: no AYN, so not the Thor. It could be offered where `FeatureStatus` says it is there, but it cannot be what LFG relies on.

So the choice is between two runtimes LFG ships itself:

| | llama.cpp (GGUF) | LiteRT-LM (`.litertlm`) |
|---|---|---|
| Comes as | source, a submodule built by our CMake like hoshidicts | an AAR from Maven, Kotlin API |
| Models | any GGUF on Hugging Face | Gemma 3/3n/4, Qwen, Phi: what Google converted |
| Runs on | CPU (Adreno OpenCL exists; the 740 is not on its tested list) | CPU, GPU, NPU |
| Best small JA→EN model (below) | yes | no: LFM2 has no `.litertlm` |
| Gemma 4 E2B memory | 4.4 GB resident here | less: it keeps per-layer embeddings out of memory |

**Recommended: llama.cpp, on the CPU.** It runs the model that came out best for its size, lets anyone add a GGUF later, and builds the way LFG already builds hoshidicts. The GPU is the game's: an emulator wants all of it, and a translation fighting it for frames is worse than one that takes a second on two cores. LiteRT-LM is the fallback if Gemma 4 E2B turns out to be the only model worth offering and its memory on llama.cpp is too much for the Thor.

## What was measured

llama.cpp (master of 2026-12-12) on this container: 4 x86 cores, CPU only, `llama-server`'s chat completions, temperature 0. Fourteen lines from two made-up scenes (a visual novel's banter, an RPG's elder, menus and battle text, slang, a tsundere line), each sent with LFG's own `Translator.system` and `Translator.prompt` and up to ten lines before it. LFM2-ENJP was sent the line alone, as its card requires.

| Model | File | Resident | Per line | Out | Verdict |
|---|---|---|---|---|---|
| LiquidAI LFM2-350M-ENJP-MT Q4_K_M | 229 MB | 0.5 GB | 0.2 s | ~100 tok/s | Good for its size. Slips: "yuu" for Yui, "I'm going back" for 戻るぞ, "this guy is totally ineffective" for こいつ全然効いてねえ. JA↔EN only, no context. |
| Google Gemma 4 E2B Q4_0 | 2.8 GB | 4.4 GB | 0.9 s | ~24 tok/s | Best. Uses the context; got べ、別に…んだからね right. Once left a line in Japanese. Every language LFG teaches. |
| Google TranslateGemma 4B Q4_K_M | 2.5 GB | — | 4.4 s | ~9 tok/s | No. LFG's context prompt confuses it: it translated the context instead, and once repeated the line before. Needs its own template, and is four times slower than E2B. |
| LiquidAI LFM2.5-1.2B-JP Q4_K_M | 731 MB | — | 1.2 s | ~30 tok/s | No. Leaked `<line>` tags, made up three lines of dialogue, read マジ as "Magic". |

Every answer is in `local-model-outputs.md`. These are a desktop's speeds; the Thor has one big core (Cortex-X3) and seven smaller, so its speeds are unknown until step 1. Nothing here says what a game's frame rate does while it runs.

### The other features

Gemma 4 E2B Q4_0 (with its 557 MB vision file for the picture) and Gemma 4 E4B Q4_0 (4.6 GB), with `Explainer`, `LineAsker`, `Recapper` and `Asker`'s prompts for Japanese into English, copied from the code. The long texts are the first 150 sentences of Dazai's 走れメロス (Aozora Bunko), standing in for a game's lines. The models may know that story already, so the recap may look better than it would for an unknown game.

| Feature | E2B | E4B | Verdict |
|---|---|---|---|
| Explain | Got the meaning backwards: 除かなければならぬ as "must not exclude". Romaji, though told not to. Read 邪智暴虐 as じゃぼぼうぎゃく. No QUESTIONS line, so `Explainer.split` finds no questions. LFG's dictionary readings in the prompt (`LineWords`) fixed the readings but not the meaning. 7 s. | Meaning right; romaji, and かの as "kaka no". 13 s. | No |
| Grammar tile | Two points for a line with four; repeated the words as their own dictionary form. | One point. | No |
| Readings tile | One word of four (日), even with the dictionary's readings in the prompt. | One of four. | No |
| Nuance tile | Right: resigned, blunt, ぞ firm. | Right, and shorter. | Perhaps |
| Scene (60 lines) | One sentence, about the last line only, where three or four were asked for. | The same. | No |
| Next (150 lines) | Repeated the last line back. | The same. | No |
| Recap (150 lines) | Valid JSON (in a code fence, which `OpenRouter.jsonIn` reads past), two right arcs, seven moments on the right lines. 36 s. | Valid JSON, one arc, a better "last". 60 s. | Yes, with small pieces |
| Ask, with the screen | Read the menu and the enemy's name off the picture. Took じゅもん for "dialogue" (it is spells). | Not tried (no vision file loaded). | Not without the web |
| Ask, needing the web | "Check the in-game map": no help, but made nothing up. | — | No |

Recap's speed is the catch. LFG sends up to 2,000 lines at a time (`Recapper.CHUNK`), about 50,000 tokens: minutes of reading on a phone and gigabytes of cache. With the device's model it would go in pieces of about 150 lines, each carrying the recap so far (the prompt already does), written in the background after the game closes, while charging.

E4B is three times slower than E2B and still fails Explain, so it is not worth its 4.6 GB on a handheld.

Licences: Gemma 4 is Apache-2.0. LFM2 is Liquid's LFM Open License 1.0: free below USD 10 M a year of revenue. LFG never ships either: the user downloads them from Hugging Face.

## How it would work

1. **Settings › Translation › On this device.** A short list, not a file picker:
   - "Japanese ↔ English, small" — LFM2-350M-ENJP-MT, 229 MB. Shown only when learning Japanese and translating into English.
   - "Every language" — Gemma 4 E2B, 2.8 GB. Shown with its size; on a device under 12 GB of memory (`ActivityManager.MemoryInfo.totalMem`) it says it may close the game.
   Downloaded by Android's download manager from Hugging Face's `resolve/main` address, checked against the file's SHA-256 (the `lfs.oid` Hugging Face lists), following "Wi-Fi only". Kept in `files/models/`, never in a backup.
2. **Which one translates.** With a key: OpenRouter, then the device's model when OpenRouter cannot be reached, then ML Kit. With no key: the device's model, then ML Kit. `Prefs.translateReady` counts a downloaded model. A translation from it is marked like ML Kit's, `(on this device)`, so it is never taken for the model Settings picked.
3. **The prompt.** Gemma gets `Translator.system` and `Translator.fullPrompt` unchanged, so `AskLanguageTest` still holds them. LFM2-ENJP gets the system line "Translate to English." and the line alone: its card says it works with nothing else, and it takes no context.
4. **Its own process.** The model runs in a service with `android:process=":model"`. When Android needs memory it kills that, not the reading service; the next line loads it again. It is let go after two minutes without a line.
5. **Gentle with the game.** Two threads by default, at background priority; one line at a time; a line read while one is being translated waits.
6. **The code.** `third_party/llama.cpp` as a submodule, built into `liblfg_model.so` by `app/src/main/cpp` (CPU only, arm64-v8a and x86_64). A small JNI: load, generate with a callback per piece (so it streams into the card as OpenRouter's answers do), stop, unload. A `DeviceModel` class beside `OfflineTranslator`, handed to `Translator` the same way.

## Steps

1. **Spike on the Thor.** Build `liblfg_model.so` and a debug-only bench like `OcrBench` that translates a folder of lines. Measure for both models, with 2 and 4 threads: load time, time to first token, tokens a second, memory; then again with a PS2 or Switch game running, watching its frame rate. Measure the APK's growth (desktop libraries are about 9 MB unstripped). **Go or stop here.**
2. Download, checksum, delete, in Settings › Translation; a row in `SettingsIndex.ALL`.
3. `DeviceModel` in `Translator`, the mark, `translateReady`, the card's translation.
4. "Every line" with the small model.
5. Later, with Gemma 4 E2B only: Recap in pieces of about 150 lines, in the background; then perhaps the Nuance tile. Explain, the other tiles, Scene, Next and Ask stay with OpenRouter, or with the address below.

## A cheaper door, worth doing either way

OpenRouter speaks OpenAI's chat completions, and so do Ollama, LM Studio and llama.cpp's own server. Letting Settings name another address (`OpenRouter.API`), with the key optional and the web search tool and `reasoning` sent only to OpenRouter, lets someone use a big model on their own PC over Wi-Fi for everything, Ask and Recap included. A few dozen lines; no model on the device. Since a phone-sized model cannot do Explain or the wheel's questions, this is the only way to have those without OpenRouter. Ask would still lack the web search.

## Open questions

- Is Gemma 4 E2B's 4.4 GB on llama.cpp acceptable on a 16 GB Thor with a game running? If not, does LiteRT-LM's smaller footprint justify a second runtime for it alone?
- Does a translation on two big cores cost a heavy game frames, and how many?
- Should "Add your own GGUF" come later, for people who know which model they want?
