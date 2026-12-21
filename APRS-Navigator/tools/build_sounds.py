#!/usr/bin/env python3
"""Genera los avisos sonoros de APRS Navigator (res/raw).

Diseño tipo sonar/radar: un ping (transmisiones, agudo) o un tono grave
(recepciones) seguido de ecos que se van apagando.

  - tx_ping_short.wav : ping agudo + 2 ecos  (~0,28 s)  baliza periódica
  - tx_ping_long.wav  : ping agudo + 4 ecos  (~1,08 s)  consulta ?APRSP
  - rx_low_short.wav  : tono grave + 2 ecos  (~0,28 s)  trama recibida / ACK
  - rx_low_long.wav   : tono grave + 4 ecos  (~1,08 s)  respuesta a ?APRSP

Los cortos y los largos comparten timbre, pero el largo dura casi cuatro
veces más y arrastra una cola de ecos larga, para distinguirlos de oído.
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
    # (retardos de los ecos en ms, ganancia de cada eco)
    short_echoes = ([95.0, 190.0], [0.42, 0.17])
    long_echoes = ([220.0, 440.0, 660.0, 880.0], [0.50, 0.30, 0.17, 0.09])

    write_wav("tx_ping_short.wav", synth(TX_FREQ, 70.0, *short_echoes))
    write_wav("tx_ping_long.wav", synth(TX_FREQ, 180.0, *long_echoes))
    write_wav("rx_low_short.wav", synth(RX_FREQ, 70.0, *short_echoes))
    write_wav("rx_low_long.wav", synth(RX_FREQ, 180.0, *long_echoes))


if __name__ == "__main__":
    main()
