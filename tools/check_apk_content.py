"""Detect packaging transformations that would break offline region lookup."""
import gzip
import sys
import zipfile

if len(sys.argv) < 2:
    raise SystemExit("usage: check_apk_content.py <apk> [another.apk]")
for filename in sys.argv[1:]:
    with zipfile.ZipFile(filename) as z:
        assert not z.testzip(), filename
        # aapt transparently removes .gz and expands assets with that suffix.
        # Use .wfg to preserve the gzip stream consumed by the device-side index.
        assert 'assets/jma_areas.bin' not in z.namelist()
        raw = z.read("assets/jma_areas.wfg")
        assert raw.startswith(b"\x1f\x8b"), (filename, "missing gzip payload")
        assert len(gzip.decompress(raw)) > 1_000_000, filename
        assert len(z.read("assets/jma_week_area05.json")) > 100, filename
        assert "AndroidManifest.xml" in z.namelist(), filename
        assert not any(n.endswith((".p12", ".jks", ".keystore", ".pfx")) for n in z.namelist()), filename
        print(f"{filename}: required assets (gzip intact) and key-file exclusion OK")
