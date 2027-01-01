# MineNorns 3.3 local agent server

Keep `work_log.py` alongside `jev_server.py` when updating. Restart the service to load both files. The game supplies a compact record of verified actions with relative directions. The helper resolves work questions, checks quantities and titles, and separates results from gifts, intentions and observations. For ambiguous questions or unsupported claims it can ask the local model for a single classification letter. Dialogue has no access to block or item operations.

Dolores uses the local model for natural-language votes and dialogue. Minecraft selects the facts for each question and owns memory and actions. The Python service sends text to llama.cpp and returns a choice distribution or one spoken line.

[OpenBMB’s DSpark checkpoint](https://huggingface.co/openbmb/MiniCPM-V-4.7-1B-DSpark-gguf#usage-with-llamacpp) proposes tokens for the matching [MiniCPM-V 4.7 1B target](https://huggingface.co/openbmb/MiniCPM-V-4.7-1B-gguf). The target verifies those tokens. Both GGUFs are required. MineNorns uses the Q4_K_M target and the Q8_0 draft, about 910 MB together. No vision projector, images or screenshots are used.

The [Qwen3.5-4B GGUFs](https://huggingface.co/unsloth/Qwen3.5-4B-GGUF) run individually. Use `-Model Qwen8` for Q8_0 (4.48 GB) or `-Model Qwen` for Q4_K_M (2.74 GB). Setup remembers this selection. Use `-Model MiniCPM` for the smaller pair. Start and smoke can temporarily override the selection with the same flag. Only one model configuration runs at a time. Allow extra memory for the context and Minecraft.

## Windows x64

### 双击启动

1. 完整解压 Windows 安装包后双击根目录的 `Start-AI.cmd`。使用 Modrinth 整合包时，打开实例的游戏目录，在 `MineNorns` 文件夹内双击它。不要直接在压缩包里运行。
2. 回车沿用已选模型和后端。首次默认选择 Qwen8，可输入 2 选 Qwen 或 3 选 MiniCPM。检测到支持 CUDA 12.4 的 NVIDIA 驱动时优先使用显卡。输入 C 可改为纯 CPU，速度通常较慢。
3. 首次需要下载时，检查列出的容量，输入 Y 确认。llama.cpp 的 CPU 压缩包约 27 MB，CUDA 版合计约 779 MB，解压另需空间。下载中断可重新双击。程序会核对 SHA-256 并复用缓存。
4. 看到 `MineNorns is ready` 后即可进入游戏。保持窗口打开，结束时按 Ctrl+C。更换安装目录时，请先停服，再把原有 `jev-server\.runtime` 整个文件夹放进新版 `jev-server` 中，以复用模型和设置。

启动器会查找 Python 3.10 或更新版本。若没有可用版本，将在确认后下载约 11 MB 的 [Python 3.13.12 官方嵌入版](https://www.python.org/downloads/release/python-31312/)，校验后仅解压到本地 `.runtime`，不修改系统 PATH。使用 Windows 10 或 11 自带的 PowerShell 5.1 和 curl.exe 即可。

### Command line

For a guided Windows installation, double-click `Start-AI.cmd` next to the extracted `jev-server` folder. The launcher reuses your selections and offers a local Python runtime if needed. For manual setup, install Python 3.10 or newer with `python` on PATH. The bridge uses only the standard library. Run these commands from the repository root.

```powershell
powershell -ExecutionPolicy Bypass -File jev-server\setup.ps1 -Model Qwen8
powershell -ExecutionPolicy Bypass -File jev-server\smoke.ps1
powershell -ExecutionPolicy Bypass -File jev-server\start.ps1
```

* Setup uses CUDA 12.4 by default. Append `-Cpu` to the setup command to select the CPU build. Smoke and start remember that choice. Setup keeps the old Jev weights, checks SHA-256 hashes and can resume partial downloads. Use `-Force` to reinstall the selected [llama.cpp b13331 binaries](https://github.com/ggml-org/llama.cpp/releases/tag/b13331) from verified archives.
* For MiniCPM both launchers check that DSpark proposes tokens. Smoke also tests model decisions, player dialogue and English and Chinese NPC exchanges, then shuts down its own processes. Run it before starting the server. If the server is already running, use `python jev-server/jev_server.py --probe http://127.0.0.1:8765`.
* Start keeps llama.cpp on `127.0.0.1:8766` and the game-facing HTTP service on `127.0.0.1:8765`. Press Ctrl+C to stop both. Logs and models live under the ignored `jev-server/.runtime/` directory. For alternate ports pass `-LlamaPort` and `-JevPort` to either launch command. Point the mod at the game-facing port in `config/minenorns-jev.json`.

## Manual launch on Linux or macOS

Use a llama.cpp build whose `llama-server --help` lists `draft-dspark`. Download the [target GGUF](https://huggingface.co/openbmb/MiniCPM-V-4.7-1B-gguf/resolve/e81247fa2eac0d99e43aeac55da199221959af15/MiniCPM-V-4_7-1B-Q4_K_M.gguf) and [draft GGUF](https://huggingface.co/openbmb/MiniCPM-V-4.7-1B-DSpark-gguf/resolve/2158deac9b84332810676e8dee826135af92014d/dspark-MiniCPM-V-4_7-1B-Q8_0.gguf) into the working directory. Compare their SHA-256 hashes with [models.ps1](models.ps1). Launch the two services in separate terminals.

```sh
llama-server -m MiniCPM-V-4_7-1B-Q4_K_M.gguf \
  -md dspark-MiniCPM-V-4_7-1B-Q8_0.gguf \
  --spec-type draft-dspark --spec-draft-n-max 15 \
  -ngl 99 -ngld 99 -fa on -c 16384 --parallel 4 \
  -b 512 -ub 256 --cache-ram 128 \
  -a minicpm-v-4.7-1b --no-mmproj --jinja --reasoning off \
  --no-chat-input-special --host 127.0.0.1 --port 8766
```

```sh
python3 jev-server/jev_server.py --backend llamacpp --llama-url http://127.0.0.1:8766
```

Use `-ngl 0 -ngld 0` for CPU inference. The legacy `--backend mlx` supports Jev choices only. Use llama.cpp for the MiniCPM pair and generated speech.

## Local HTTP API

Keep both services on loopback. They have no authentication. Prompts can include nearby chat, selected memories and authored character details.

| Request | Input | Result |
| --- | --- | --- |
| `GET /health` | None | Bridge status, backend, speech, roleplay, peer and intention support, decision statistics. Restart the updated bridge if `roleplay`, `peer` or `intention` is missing |
| `POST /v1/decide` | `state` up to 6,000 characters, `question` 1–300, `options` 2–20 distinct strings of 1–200 characters | `probabilities` in input order, zero-based `best`, `cached` and `ms` |
| `POST /v1/speak` | `state` 1–1,800 characters, `speaker` 1–64 and `message` 1–300 | `text` up to 160 characters and `ms` |
| `POST /v1/roleplay` | `persona` up to 560 characters, `guidance` up to 760, `state` up to 1,600, `speaker`, `message` and up to 10 tools with a name and description | One offered `tool`, `text` and `ms` |
| `POST /v1/intention` | `persona` up to 560 characters and `state` up to 1,500 | One first-person wish of up to 160 characters in `text` and `ms` |
| `POST /v1/peer` | `persona` up to 560 characters, `state` up to 1,500, `peer` up to 40, `message` up to 160 and `choices` with a name and description of up to 160 characters each | One offered `tool`, a spoken line in `text` or an empty string for `pass`, and `ms` |

For a player turn, offer `talk` first. For a background decision, leave both speaker and message empty and offer `idle` first. A background action is silent unless the model chooses `greet`. The game associates each name with a local implementation and checks availability at execution time. No coordinates, inventory changes or commands are accepted as model parameters.

Dolores uses `/v1/decide` for the semantic network and `/v1/roleplay` for speech. Player turns offer only `talk`. The network can also choose to greet, in which case Jev can supply a greeting or remain silent. The following endpoints are retained for clients using the earlier multi-character protocol.

### Personal intentions

The game can ask `/v1/intention` what a character wants next. A baker who remembers a neighbour asking for bread and sees a nearby furnace might think “I want to check the ovens.” The bridge returns a short first-person wish in English or Chinese. It can influence later decisions. It grants no new actions, creates no inventory items and records no visit or agreement.

### NPC conversations

Each request to `/v1/peer` represents **one character’s turn**. Give it that NPC’s own persona, needs, observations and memories of the other NPC. The `peer` field names the other character. The bridge keeps no conversation history.

1. For an opening, set `message` to an empty string. Offer `chat`, `pass` and up to four possible invitations named `invite_0` through `invite_3`. A pass ends the exchange silently.
2. For the answer, switch to the other NPC’s perspective and set `message` to the opening line. Offer `reply` for a chat. For an invitation offer both `decline` and `accept` with descriptions of the specific proposal.
3. Only the game can commit a shared plan. It checks the selected invitation, the other NPC’s decision and current world conditions. Spoken text never triggers an action.

Requests use UTF-8 JSON. Decision scores can be reused for an identical question, context and option list for 15 seconds. Generated lines are uncached. Busy or invalid responses let the game continue locally.
