"""Louder copy of a 16 kHz mono WAV: boost.py <in.wav> <out.wav> -> prints the peak and the gain used."""
import array, sys, wave
w = wave.open(sys.argv[1]); a = array.array("h", w.readframes(w.getnframes()))
pk = max(abs(x) for x in a) or 1
g = max(1, min(30000 // pk, 40))
b = array.array("h", [max(-32768, min(32767, x * g)) for x in a])
o = wave.open(sys.argv[2], "w"); o.setnchannels(1); o.setsampwidth(2); o.setframerate(16000); o.writeframes(b.tobytes())
print("samples", len(a), "peak", pk, "gain", g)
