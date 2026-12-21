#!/usr/bin/env python3
"""Genera los avisos sonoros de APRS Navigator (res/raw).

Diseño tipo sonar/radar: un ping seguido de dos ecos que se van apagando.
Los cuatro avisos tienen exactamente la misma forma; solo cambian:

  - el tono: agudo en las transmisiones, grave en las recepciones;
  - la duración: el largo es el corto estirado en el tiempo (LONG_FACTOR).

  - tx_ping_short.wav : agudo corto  baliza periódica
  - tx_ping_long.wav  : agudo largo  consulta ?APRSP
  - rx_low_short.wav  : grave corto  trama recibida
  - rx_low_long.wav   : grave largo  respuesta a ?APRSP
"""
import math
import os
import struct
import wave

SR = 22050
OUT_DIR = os.path.join(os.path.dirname(__file__), "..", "app", "src", "main", "res", "raw")

# Frecuencias: transmisión aguda (ping), recepción más grave.
TX_FREQ = 1568.0   # G6
RX_FREQ = 659.25   # E5

ATTACK_S = 0.004
RELEASE_S = 0.020

# Forma común (la del aviso corto).
PING_MS = 70.0
ECHO_DELAYS_MS = (95.0, 190.0)
ECHO_GAINS = (0.42, 0.17)
LONG_FACTOR = 3.86


def synth(freq, ping_ms, echo_delays_ms, echo_gains):
    """Ping con ataque rápido y caída exponencial, más ecos atenuados.

    Cada eco baja ligeramente de tono (como un eco que se aleja) y suena
    más apagado que el anterior.
    """
    ping_s = ping_ms / 1000.0
    tail_s = (max(echo_delays_ms) / 1000.0) if echo_delays_ms else 0.0
    n = int(SR * (ping_s + tail_s + 0.02))
    buf = [0.0] * n

    def add_burst(start_s, gain, f):
        start = int(SR * start_s)
        tau = ping_s / 2.6
        count = int(SR * ping_s)
        for i in range(count):
            idx = start + i
            if idx >= n:
                break
            t = i / SR
            env = min(1.0, t / ATTACK_S)
            env *= math.exp(-t / tau)
            if t > ping_s - RELEASE_S:
                env *= max(0.0, (ping_s - t) / RELEASE_S)
            # Armónico fundamental + leve segundo armónico para un timbre más metálico.
            buf[idx] += gain * env * (
                0.85 * math.sin(2.0 * math.pi * f * t)
                + 0.15 * math.sin(2.0 * math.pi * f * 2.0 * t)
            )

    add_burst(0.0, 1.0, freq)
    for k, (delay_ms, gain) in enumerate(zip(echo_delays_ms, echo_gains)):
        echo_freq = freq * (1.0 - 0.012 * (k + 1))
        add_burst(delay_ms / 1000.0, gain, echo_freq)

    peak = max(abs(v) for v in buf) or 1.0
    scale = 0.88 / peak
    return [int(32767 * max(-1.0, min(1.0, v * scale))) for v in buf]


def write_wav(name, samples):
    path = os.path.join(OUT_DIR, name)
    with wave.open(path, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(SR)
        w.writeframes(b"".join(struct.pack("<h", s) for s in samples))
    print(f"{name}: {len(samples) / SR * 1000:.0f} ms, {len(samples)} muestras")


def main():
    os.makedirs(OUT_DIR, exist_ok=True)
    for name, freq in (("tx_ping", TX_FREQ), ("rx_low", RX_FREQ)):
        for suffix, factor in (("short", 1.0), ("long", LONG_FACTOR)):
            write_wav(f"{name}_{suffix}.wav", synth(
                freq, PING_MS * factor, [d * factor for d in ECHO_DELAYS_MS], ECHO_GAINS))


if __name__ == "__main__":
    main()
