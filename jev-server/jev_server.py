"""Shared Jev-style decision server for MineNorns.

Uses Python standard library only for HTTP, caching, concurrency, and llama.cpp
integration. Supports llamacpp (CUDA/CPU GGUF), mlx (Apple Silicon), and mock
backends.
"""

from __future__ import annotations

import argparse
from collections import OrderedDict
import hashlib
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import importlib.util
import json
import math
import os
import sys
import threading
import time
import urllib.error
import urllib.parse
import urllib.request

LETTERS = "ABCDEFGHIJKLMNOPQRSTUVWXYZ"
MAX_OPTIONS = 20
HEADER = (
    "You are a decision function. Read the state, then answer the question "
    "by choosing exactly one option.\n\n"
)
DEFAULT_MLX_REPO = "chaoliangUNSW/Jev-Style-Qwen3.5-2B-Decision-MLX-bf16"
CACHE_CAPACITY = 256
CACHE_TTL_SECONDS = 15.0


def _clean_inline(text: str) -> str:
    return text.replace("\r\n", " ").replace("\r", " ").replace("\n", " ").strip()


def build_prompt(state: str, question: str, options: list[str]) -> str:
    q = _clean_inline(question)
    lines = "\n".join(f"{LETTERS[i]}. {_clean_inline(opt)}" for i, opt in enumerate(options))
    return f"{HEADER}[State]\n{state}\n\n[Question]\n{q}\n\n[Options]\n{lines}\n\nAnswer:"


def _softmax(logits: list[float]) -> list[float]:
    peak = max(logits)
    exps = [math.exp(x - peak) for x in logits]
    total = sum(exps)
    return [e / total for e in exps]


def _urlopen(req: urllib.request.Request, timeout: float):
    host = (urllib.parse.urlparse(req.full_url).hostname or "").lower()
    if host in ("127.0.0.1", "localhost", "::1"):
        opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
        return opener.open(req, timeout=timeout)
    return urllib.request.urlopen(req, timeout=timeout)


class LlamaCppBackend:
    name = "llamacpp"

    def __init__(self, base_url: str = "http://127.0.0.1:8766", model: str = "jev-style", timeout: float = 10.0):
        self.base_url = base_url.rstrip("/")
        self.model = model
        self.timeout = timeout

    def score(self, state: str, question: str, options: list[str]) -> list[float]:
        prompt = build_prompt(state, question, options)
        payload = {
            "model": self.model,
            "messages": [{"role": "user", "content": prompt}],
            "max_tokens": 1,
            "temperature": 0,
            "logprobs": True,
            "top_logprobs": MAX_OPTIONS,
        }
        req = urllib.request.Request(
            f"{self.base_url}/v1/chat/completions",
            data=json.dumps(payload).encode("utf-8"),
            headers={"Content-Type": "application/json"},
            method="POST",
        )
        with _urlopen(req, timeout=self.timeout) as resp:
            data = json.loads(resp.read().decode("utf-8"))
        top_list = data["choices"][0]["logprobs"]["content"][0]["top_logprobs"]
        if not top_list:
            raise RuntimeError("llama-server returned empty top_logprobs")
        top: dict[str, float] = {}
        for item in top_list:
            tok = item["token"].strip()
            lp = float(item["logprob"])
            if tok not in top or lp > top[tok]:
                top[tok] = lp
        floor = min(top.values()) - 5.0
        logits = [top.get(LETTERS[i], floor) for i in range(len(options))]
        return _softmax(logits)


class MlxBackend:
    name = "mlx"

    def __init__(self, repo: str = DEFAULT_MLX_REPO):
        self.repo = repo
        self._lock = threading.Lock()
        self._model = None

    def _load(self):
        with self._lock:
            if self._model is not None:
                return self._model
            try:
                from jev_style_mlx import JevStyle  # type: ignore
            except ImportError:
                from huggingface_hub import hf_hub_download  # type: ignore

                script_path = hf_hub_download(repo_id=self.repo, filename="jev_style_mlx.py")
                spec = importlib.util.spec_from_file_location("jev_style_mlx", script_path)
                if spec is None or spec.loader is None:
                    raise RuntimeError(f"Unable to load jev_style_mlx.py from {self.repo}")
                mod = importlib.util.module_from_spec(spec)
                sys.modules["jev_style_mlx"] = mod
                spec.loader.exec_module(mod)
                JevStyle = mod.JevStyle
            self._model = JevStyle(self.repo)
            return self._model

    def score(self, state: str, question: str, options: list[str]) -> list[float]:
        model = self._load()
        q = _clean_inline(question)
        cleaned = [_clean_inline(o) for o in options]
        ranked = model.decide(state, q, cleaned)
        probs_by_opt = dict(ranked)
        probs = [float(probs_by_opt[opt]) for opt in cleaned]
        total = sum(probs)
        return [p / total for p in probs] if total > 0 else [1.0 / len(options)] * len(options)


class MockBackend:
    name = "mock"

    def score(self, state: str, question: str, options: list[str]) -> list[float]:
        prompt = build_prompt(state, question, options)
        logits: list[float] = []
        for opt in options:
            digest = hashlib.sha256((prompt + "\n" + opt).encode("utf-8")).digest()
            val = int.from_bytes(digest[:4], "big") / 0xFFFFFFFF
            logits.append(val * 3.0)
        return _softmax(logits)


class DecisionService:
    def __init__(self, backend, concurrency: int = 4):
        self.backend = backend
        self.semaphore = threading.BoundedSemaphore(concurrency)
        self._lock = threading.Lock()
        self._cache: OrderedDict[str, tuple[float, list[float]]] = OrderedDict()
        self.decisions = 0
        self.total_ms = 0.0

    def health(self) -> dict:
        with self._lock:
            decisions = self.decisions
            avg_ms = round(self.total_ms / decisions, 2) if decisions else 0.0
        return {
            "ok": True,
            "backend": self.backend.name,
            "decisions": decisions,
            "avg_ms": avg_ms,
        }

    def validate(self, body: object) -> tuple[str, str, list[str]]:
        if not isinstance(body, dict):
            raise ValueError("Request body must be a JSON object")
        state = body.get("state")
        question = body.get("question")
        options = body.get("options")
        if not isinstance(state, str) or len(state) > 6000:
            raise ValueError("state must be a string of at most 6000 characters")
        if not isinstance(question, str):
            raise ValueError("question must be a string")
        q_clean = _clean_inline(question)
        if not (1 <= len(q_clean) <= 300) or len(question) > 300:
            raise ValueError("question must be 1 to 300 characters")
        if not isinstance(options, list) or not (2 <= len(options) <= MAX_OPTIONS):
            raise ValueError(f"options must contain 2 to {MAX_OPTIONS} items")
        seen: set[str] = set()
        for opt in options:
            if not isinstance(opt, str):
                raise ValueError("each option must be a string")
            stripped = _clean_inline(opt)
            if not (1 <= len(stripped) <= 200) or len(opt) > 200:
                raise ValueError("each option must be 1 to 200 characters")
            if stripped in seen:
                raise ValueError("options must be unique after stripping")
            seen.add(stripped)
        return state, question, options

    def decide(self, state: str, question: str, options: list[str]) -> tuple[dict, int]:
        prompt = build_prompt(state, question, options)
        key = hashlib.sha1(prompt.encode("utf-8")).hexdigest()
        now = time.monotonic()

        with self._lock:
            entry = self._cache.get(key)
            if entry is not None:
                ts, cached_probs = entry
                if now - ts <= CACHE_TTL_SECONDS:
                    self._cache.move_to_end(key)
                    best = max(range(len(cached_probs)), key=cached_probs.__getitem__)
                    self.decisions += 1
                    return {
                        "probabilities": cached_probs,
                        "best": best,
                        "cached": True,
                        "ms": 0.0,
                    }, 200
                del self._cache[key]

        if not self.semaphore.acquire(timeout=2.0):
            return {"error": "busy"}, 503

        t0 = time.perf_counter()
        try:
            probs = self.backend.score(state, question, options)
        except Exception as exc:  # noqa: BLE001
            return {"error": str(exc)}, 502
        finally:
            self.semaphore.release()

        elapsed_ms = round((time.perf_counter() - t0) * 1000.0, 2)
        best = max(range(len(probs)), key=probs.__getitem__)

        with self._lock:
            self._cache[key] = (time.monotonic(), probs)
            self._cache.move_to_end(key)
            while len(self._cache) > CACHE_CAPACITY:
                self._cache.popitem(last=False)
            self.decisions += 1
            self.total_ms += elapsed_ms

        q_short = _clean_inline(question)[:60]
        opt_short = _clean_inline(options[best])[:40]
        print(f"[jev] {q_short!r} -> {opt_short!r} ({probs[best]:.3f}) in {elapsed_ms:.1f} ms", flush=True)

        return {
            "probabilities": probs,
            "best": best,
            "cached": False,
            "ms": elapsed_ms,
        }, 200


def make_handler(service: DecisionService):
    class Handler(BaseHTTPRequestHandler):
        protocol_version = "HTTP/1.1"

        def _send_json(self, code: int, payload: dict) -> None:
            raw = json.dumps(payload).encode("utf-8")
            self.send_response(code)
            self.send_header("Content-Type", "application/json; charset=utf-8")
            self.send_header("Content-Length", str(len(raw)))
            self.end_headers()
            self.wfile.write(raw)

        def do_GET(self) -> None:  # noqa: N802
            if self.path == "/health":
                self._send_json(200, service.health())
            else:
                self._send_json(404, {"error": "not found"})

        def do_POST(self) -> None:  # noqa: N802
            if self.path != "/v1/decide":
                self._send_json(404, {"error": "not found"})
                return
            try:
                length = int(self.headers.get("Content-Length", "0"))
            except ValueError:
                self._send_json(400, {"error": "invalid Content-Length"})
                return
            raw = self.rfile.read(length)
            try:
                body = json.loads(raw.decode("utf-8"))
                state, question, options = service.validate(body)
            except (UnicodeDecodeError, json.JSONDecodeError, ValueError) as exc:
                self._send_json(400, {"error": str(exc)})
                return
            payload, code = service.decide(state, question, options)
            self._send_json(code, payload)

        def log_message(self, fmt: str, *args) -> None:  # noqa: A003
            return

    return Handler


def create_server(host: str, port: int, service: DecisionService) -> ThreadingHTTPServer:
    return ThreadingHTTPServer((host, port), make_handler(service))


def _post_json(url: str, payload: dict, timeout: float = 15.0) -> dict:
    req = urllib.request.Request(
        url,
        data=json.dumps(payload).encode("utf-8"),
        headers={"Content-Type": "application/json"},
        method="POST",
    )
    with _urlopen(req, timeout=timeout) as resp:
        return json.loads(resp.read().decode("utf-8"))


def run_probe(base_url: str) -> int:
    url = base_url.rstrip("/")
    news_opts = ["World", "Sports", "Business", "Science/Technology"]
    news_res = _post_json(
        f"{url}/v1/decide",
        {
            "state": "Shares of the chipmaker jumped 8% after it raised its full-year revenue forecast.",
            "question": "Which news section does this article belong to?",
            "options": news_opts,
        },
    )
    print("News probe:", list(zip(news_opts, [round(p, 4) for p in news_res["probabilities"]])), f"ms={news_res['ms']}")
    if news_opts[news_res["best"]] != "Business":
        print(f"ERROR: expected Business on top, got {news_opts[news_res['best']]}", file=sys.stderr)
        return 1

    npc_opts = ["Fresh loaves, two emeralds each.", "The mine is north of town.", "Say nothing"]
    npc_res = _post_json(
        f"{url}/v1/decide",
        {
            "state": 'You are Iris, a shopkeeper. It is about 8 in the morning. Steve just said to you: "Do you sell bread?"',
            "question": "Which line should you say now?",
            "options": npc_opts,
        },
    )
    probs = npc_res["probabilities"]
    print("NPC probe :", list(zip(npc_opts, [round(p, 4) for p in probs])), f"ms={npc_res['ms']}")
    if len(probs) != 3 or abs(sum(probs) - 1.0) > 1e-3:
        print(f"ERROR: invalid NPC probability distribution: {probs}", file=sys.stderr)
        return 1

    sem_opts = [
        "Yes, the player's reply has that meaning or intent",
        "No, the player's reply means something else",
    ]
    sem_q = 'Does the player\'s latest message match the meaning or intent of "Not today, sheriff, apologies"?'
    refuse_res = _post_json(
        f"{url}/v1/decide",
        {
            "state": 'You are Sheriff Pickett. You asked the player to hunt Hector Escaton. Just now, Teddy said to you: "no thank you"',
            "question": sem_q,
            "options": sem_opts,
        },
    )
    accept_res = _post_json(
        f"{url}/v1/decide",
        {
            "state": 'You are Sheriff Pickett. You asked the player to hunt Hector Escaton. Just now, Teddy said to you: "yes, count me in!"',
            "question": sem_q,
            "options": sem_opts,
        },
    )
    print(
        "Semantic probe:",
        f"refuse_p={refuse_res['probabilities'][0]:.3f}",
        f"accept_p={accept_res['probabilities'][0]:.3f}",
    )
    if refuse_res["probabilities"][0] < 0.55 or accept_res["probabilities"][0] >= 0.55:
        print("ERROR: semantic match probe failed threshold check", file=sys.stderr)
        return 1
    return 0


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Shared Jev-style decision server for MineNorns")
    parser.add_argument("--backend", choices=["llamacpp", "mlx", "mock"], default="llamacpp")
    parser.add_argument("--host", default="127.0.0.1")
    parser.add_argument("--port", type=int, default=8765)
    parser.add_argument("--llama-url", default="http://127.0.0.1:8766")
    parser.add_argument("--mlx-repo", default=DEFAULT_MLX_REPO)
    parser.add_argument("--concurrency", type=int, default=4)
    parser.add_argument("--probe", metavar="URL", help="Probe a running Jev server and exit")
    args = parser.parse_args(argv)

    if args.probe:
        return run_probe(args.probe)

    if args.backend == "llamacpp":
        backend = LlamaCppBackend(args.llama_url)
    elif args.backend == "mlx":
        backend = MlxBackend(args.mlx_repo)
    else:
        backend = MockBackend()

    service = DecisionService(backend, concurrency=max(1, args.concurrency))
    server = create_server(args.host, args.port, service)
    print(f"Jev server listening on http://{args.host}:{args.port} (backend={backend.name})", flush=True)
    try:
        server.serve_forever()
    except KeyboardInterrupt:
        pass
    finally:
        server.server_close()
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
