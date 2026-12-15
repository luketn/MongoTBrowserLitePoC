"""Stage the Pages site with pinned JavaBox inputs, omitting unrelated game data."""
import hashlib
import re
import shutil
import sys
import tempfile
import urllib.request
from pathlib import Path

root = Path(__file__).resolve().parent.parent
site = root / "site"
site.mkdir(exist_ok=True)
for name in ("Launch.java", "index.html", "style.css", "lite.css", "lite.mjs", "isolate.js", "venues.json"):
    shutil.copyfile(root / "web" / name, site / name)
for name in ("build/Lite.jar", "JAVABOX-LICENSE.txt", "NOTICE.md"):
    shutil.copyfile(root / name, site / Path(name).name)

if sys.argv[1:2] == ["--release"]:
    runtime = Path(sys.argv[2])
    for line in (root / "scripts/pages.sha256").read_text().splitlines():
        expected, name = line.split()
        if hashlib.sha256((runtime / name).read_bytes()).hexdigest() != expected:
            raise ValueError("Unexpected release artifact: " + name)
        shutil.copyfile(runtime / name, site / name)
    sys.exit(0)

with tempfile.TemporaryDirectory() as temp:
    runtime = Path(sys.argv[1]) if len(sys.argv) == 2 else Path(temp)
    for line in (root / "scripts/runtime.sha256").read_text().splitlines():
        expected, name = line.split()
        path = runtime / name
        if runtime == Path(temp):
            urllib.request.urlretrieve("https://javabox-demo.brian-fec.workers.dev/" + name, path)
        if hashlib.sha256(path.read_bytes()).hexdigest() != expected:
            raise ValueError("Review changed JavaBox artifact before publishing: " + name)
    shutil.copyfile(runtime / "javabox-direct.wasm", site / "javabox-direct.wasm")
    js = (runtime / "javabox-direct.mjs").read_text()
    data = (runtime / "javabox-direct.data").read_bytes()
    table = re.search(r'loadPackage\(\{files:\[(.*?)\],remote_package_size:(\d+)\}', js)
    if not table or int(table[2]) != len(data):
        raise ValueError("Unrecognized Emscripten file table")
    files = []
    with (site / "javabox-direct.data").open("wb") as out:
        for name, start, end in re.findall(r'\{filename:"([^"]+)",start:(\d+),end:(\d+)\}', table[1]):
            if not name.startswith(("/opt/jdk/", "/opt/javabox/CompileServer")):
                continue
            offset = out.tell()
            out.write(data[int(start):int(end)])
            files.append(f'{{filename:"{name}",start:{offset},end:{out.tell()}}}')
        size = out.tell()
    js = js[:table.start(1)] + ",".join(files) + js[table.end(1):table.start(2)] + str(size) + js[table.end(2):]
    (site / "javabox-direct.mjs").write_text(js)
