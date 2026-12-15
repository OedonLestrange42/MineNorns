# MineNorns Jev Decision Server

Local HTTP decision server that powers MineNorns' shared NPC brain using **Jev-Style Qwen3.5 2B** (v1, English-only).

> **Note:** The v1 decision weights are trained on English tasks, so keep node questions, `sense` feelings, backstories, and dialogue options in English for reliable decisions.

## Windows / Linux (llama.cpp with GGUF)

1. Download `llama-server` (CUDA 12.4+ or CPU with `-Cpu`) and `Jev-Style-Qwen3.5-2B-Decision-Q8_0.gguf` (~2 GB):

   ```powershell
   powershell -ExecutionPolicy Bypass -File jev-server\setup.ps1
   ```

2. Run the end-to-end smoke probe:

   ```powershell
   powershell -ExecutionPolicy Bypass -File jev-server\smoke.ps1
   ```

3. Start the server before launching Minecraft:

   ```powershell
   powershell -ExecutionPolicy Bypass -File jev-server\start.ps1
   ```

This starts `llama-server` on `127.0.0.1:8766` and `jev_server.py` on `127.0.0.1:8765`.

## macOS Apple Silicon (MLX)

To run the exact `chaoliangUNSW/Jev-Style-Qwen3.5-2B-Decision-MLX-bf16` repository on Apple Silicon:

```bash
pip install mlx-lm
python jev-server/jev_server.py --backend mlx
```

## HTTP API

- `GET /health` → `{"ok": true, "backend": "llamacpp", "decisions": 0, "avg_ms": 0.0}`
- `POST /v1/decide`
  - Request: `{"state": "...", "question": "...", "options": ["A", "B"]}` (2–20 unique options, 1–200 chars each; question 1–300 chars; state ≤ 6000 chars)
  - Response: `{"probabilities": [0.7, 0.3], "best": 0, "cached": false, "ms": 42.1}`
