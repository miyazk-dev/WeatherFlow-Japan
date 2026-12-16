"""Check configured WeatherFlow text/background pairs in both Compose themes."""
from pathlib import Path
import re

source = (Path(__file__).resolve().parents[1] / "app/src/main/java/jp/weatherflow/japan/MainActivity.kt").read_text(encoding="utf-8")

def luminance(hex_code):
    channels = [int(hex_code[i:i + 2], 16) / 255 for i in (2, 4, 6)]
    linear = [c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4 for c in channels]
    return sum(a*b for a, b in zip(linear, (0.2126, 0.7152, 0.0722)))

pairs = [
    ("onPrimary","primary"), ("onSecondaryContainer","secondaryContainer"),
    ("onBackground","background"), ("onSurface","surface"), ("onSurfaceVariant","surfaceVariant"),
    ("primary","surface"), ("primary","background"), ("onErrorContainer","errorContainer"),
]
ranges = {
    "dark": source.split("darkColorScheme(", 1)[1].split(") else lightColorScheme")[0],
    "light": source.split("else lightColorScheme(", 1)[1].split("MaterialTheme(", 1)[0],
}
for name, body in ranges.items():
    color = dict(re.findall(r"(\w+) = Color\(0x([0-9A-F]{8})\)", body))
    color.update((key, "FFFFFFFF") for key in re.findall(r"(\w+) = Color.White", body))
    for text, surface in pairs:
        l, h = sorted([luminance(color[text]), luminance(color[surface])])
        ratio = (h + .05) / (l + .05)
        assert ratio >= 4.5, (name, text, surface, ratio)
        print(f"{name:5} {text:22} {surface:20} {ratio:5.2f}:1")
