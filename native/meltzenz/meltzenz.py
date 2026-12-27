# SPDX-License-Identifier: GPL-3.0-or-later
# Copyright (C) 2026 Meltype Contributors
"""確定した文の記録で、Zenzai (zenz) に利用者の書き方を学ばせる (試用版)。Meltype が MeltzenzLearner から動かす。

meltzenz <記録のフォルダー>: sentences.txt (読み<Tab>文<Tab>日時) のまだ学んでいない文を順に学び、
llama-server の --lora に渡す差分を「学んだ文の数-記録の要約.lora」に書いて終わる。途中で止められたら、次に state.pt の続きから学ぶ。

学び方は Meltzenz (nemucl) の軽い形: 1 文につき 1 回の更新で、よくある文 1 つを一緒に学んで、ふつうの変換を崩さないようにする。
学ぶのは上の 6 層だけ (全 12 層と 3 文ずつの形と効果が変わらず、1 文 0.4 秒で済む)。
nemucl・zenz の元のモデル・よくある文は、このプログラムと同じフォルダーに置く (リポジトリには無い)。
"""
import ctypes
import hashlib
import os
import struct
import sys
import traceback
from pathlib import Path

HERE = Path(sys.argv[0]).resolve().parent
FOLDER = Path(sys.argv[1])
SENTENCES, STATE = FOLDER / "sentences.txt", FOLDER / "state.pt"
SEED = 42
THREADS = 3
FIRST_LAYER = 6  # この層から上だけ学ぶ
SAVE_EVERY = 10  # 打ち始めると途中で止められるので、こまめに残す


def lines():
    return SENTENCES.read_bytes().splitlines(keepends=True) if SENTENCES.exists() else []


def digest(read):
    return hashlib.sha256(b"".join(read)).hexdigest()


def drop_old_results(read):
    """今の記録から学んだ、いちばん新しい結果だけを残す。
    新しい結果を書いたときには消さない (Meltype が新しい結果に気づく前に llama-server を起動すると、消えたファイルを渡してしまう)。"""
    def learned(path):
        count, mark = path.stem.split("-")
        return int(count) if digest(read[:int(count)])[:8] == mark else 0

    results = list(FOLDER.glob("*.lora"))
    newest = max(results, key=learned, default=None)
    for path in results:
        if path != newest or learned(path) == 0:
            path.unlink()


def half_width(text):
    """Meltype が zenz に渡す形と同じ (全角の英数字・記号は半角)。"""
    return "".join(chr(ord(c) - 0xFEE0) if "！" <= c <= "～" else c for c in text)


def pair(line):
    reading, text = line.decode("utf-8").split("\t")[:2]
    return half_width(reading), half_width(text), None


def write_adapter(path, names, weights):
    """LoRA を、llama-server が読む GGUF の差分として書く。"""
    def string(text):
        return struct.pack("<Q", len(text.encode())) + text.encode()

    values = {name.split("transformer.")[1]: x for name, x in zip(names, weights)}
    meta = [("general.type", 8, string("adapter")), ("general.architecture", 8, string("gpt2")),
            ("adapter.type", 8, string("lora")), ("adapter.lora.alpha", 6, struct.pack("<f", 8.0))]
    parts = {"attn.c_attn": "attn_qkv", "attn.c_proj": "attn_output", "mlp.c_fc": "ffn_up", "mlp.c_proj": "ffn_down"}
    tensors = [(f"blk.{layer}.{name}.weight.lora_{side.lower()}", values.pop(f"h.{layer}.{part}.lora_{side}.default.weight"))
               for layer in range(12) for part, name in parts.items() for side in "AB"]
    assert not values, "書き忘れた重み"
    head = b"GGUF" + struct.pack("<IQQ", 3, len(tensors), len(meta)) + b"".join(string(k) + struct.pack("<I", t) + v for k, t, v in meta)
    data = b""
    for name, x in tensors:
        head += string(name) + struct.pack("<IQQIQ", 2, *x.shape[::-1], 0, len(data))
        raw = x.contiguous().numpy().tobytes()
        data += raw + b"\0" * (-len(raw) % 32)
    path.write_bytes(head + b"\0" * (-len(head) % 32) + data)


def use_idle_time():
    """ほかの処理 (変換する llama-server など) の空いた時間だけで動く。"""
    if sys.platform == "win32":
        kernel = ctypes.WinDLL("kernel32")
        kernel.GetCurrentProcess.restype = ctypes.c_void_p
        kernel.SetPriorityClass(ctypes.c_void_p(kernel.GetCurrentProcess()), 0x40)  # IDLE_PRIORITY_CLASS
    else:
        os.nice(19)


def main():
    use_idle_time()
    os.environ.update(HF_HOME=str(HERE / "hf"), HF_HUB_OFFLINE="1", TRANSFORMERS_OFFLINE="1", OMP_NUM_THREADS=str(THREADS))
    sys.path.insert(0, str(HERE))
    sys.dont_write_bytecode = True
    import torch
    import torch.nn.functional as F
    from nemucl import fast
    from nemucl.anchors import Anchors
    from nemucl.learner import ADOPTED_IMPL, Learner
    from nemucl.spec import Spec

    torch.set_num_threads(THREADS)
    torch.manual_seed(SEED)
    learner = Learner(Spec(), SEED, "cpu", ADOPTED_IMPL)
    spec, zenz = learner.spec, learner.z
    ordinary = Anchors(HERE / "ordinary", SEED, spec.anchor_horizon)
    start = [p.detach().clone() for p in learner.params]
    names = [n for n, p in zenz.model.named_parameters() if p.requires_grad]
    for name, p in zenz.model.named_parameters():
        if p.requires_grad and int(name.split(".h.")[1].split(".")[0]) < FIRST_LAYER:
            p.requires_grad_(False)

    read = lines()
    drop_old_results(read)
    done = 0
    if STATE.exists():
        state = torch.load(STATE, weights_only=True)
        # 途中の文が消された記録では、消した文を学んだ重みを使わず、初めから学び直す
        if state["count"] <= len(read) and state["digest"] == digest(read[:state["count"]]):
            learner.load(state["learner"])
            done = state["count"]

    transformer, lm_head = fast._parts(zenz)

    def step(item, kl):
        ids, start = fast._seq(zenz, item)

        def run(blocks, h):
            for block in blocks:
                h = block(h)[0]
            return h

        def upper(h):
            return lm_head(transformer.ln_f(run(transformer.h[FIRST_LAYER:], h))[0, start - 1:len(ids) - 1])

        with torch.no_grad():
            h = run(transformer.h[:FIRST_LAYER], transformer.wte(torch.tensor([ids])) + transformer.wpe(torch.arange(len(ids))[None]))
            if kl:
                with zenz.adapter_disabled():
                    base = upper(h).log_softmax(-1)
        logits = upper(h)
        loss = F.cross_entropy(logits, torch.tensor(ids[start:]))
        if kl:
            loss = loss + kl * (base.exp() * (base - logits.log_softmax(-1))).sum(-1).mean()
        if not torch.isfinite(loss):
            raise RuntimeError("学習が発散した")
        loss.backward()

    def forgotten():
        """学ぶ間に、読んだ記録が消されたか (消した文を学んだ重みは残さない)。"""
        return lines()[:len(read)] != read

    def save_state(count):
        torch.save({"count": count, "digest": digest(read[:count]), "learner": learner.state_dict()}, FOLDER / "state.tmp")
        os.replace(FOLDER / "state.tmp", STATE)

    def write_result():
        # 平均 (EMA) に残っている、学ぶ前の値の分を除く。除かないと、300 文ほど学ぶまでほとんど効かない
        # (150 文の時点で、初めて見る文が好みどおりになったのは、除くと 40 文中 31、除かないと 4)
        kept = (1 - 1 / spec.ema_window) ** len(read)
        write_adapter(FOLDER / "lora.tmp", names, [(x - kept * x0) / (1 - kept) for x, x0 in zip(learner.ema, start)])
        os.replace(FOLDER / "lora.tmp", FOLDER / f"{len(read)}-{digest(read)[:8]}.lora")

    for i in range(done, len(read)):
        learner.opt.zero_grad(set_to_none=True)
        step(pair(read[i]), 0)
        step(ordinary.at(i + 1)[i % 3], spec.kl)
        torch.nn.utils.clip_grad_norm_([p for p in learner.params if p.grad is not None], spec.grad_clip)
        learner.opt.step()
        with torch.no_grad():
            for average, p in zip(learner.ema, learner.params):
                average.lerp_(p.detach(), 1 / spec.ema_window)
        if i + 1 == len(read) or (i + 1) % SAVE_EVERY == 0:
            if forgotten():
                return
            save_state(i + 1)
    write_result()


if __name__ == "__main__":
    try:
        main()
    except Exception:
        # 記録の中身は出さない (例外の種類と場所だけ)
        (FOLDER / "error.log").write_text(traceback.format_exc(), encoding="utf-8")
        sys.exit(1)
