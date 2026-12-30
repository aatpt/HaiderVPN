#!/usr/bin/env python3
import json
import os
import shutil
import subprocess
import urllib.request
import zipfile
from pathlib import Path


def make_test_config(mode: str) -> dict:
    if mode == "xhttp":
        stream = {
            "network": "xhttp",
            "security": "none",
            "xhttpSettings": {
                "host": "en.wikipedia.org",
                "path": "/magichttp",
                "mode": "packet-up",
                "extra": {
                    "xPaddingBytes": "100-500",
                    "scMaxEachPostBytes": 500000,
                    "scMinPostsIntervalMs": 15,
                    "xmux": {
                        "maxConcurrency": "1-2",
                        "cMaxReuseTimes": "16-32",
                        "hMaxRequestTimes": "32-64",
                        "hMaxReusableSecs": "30-60",
                        "hKeepAlivePeriod": 15,
                    },
                },
            },
            "sockopt": {"tcpKeepAliveInterval": 20, "tcpNoDelay": True},
        }
    elif mode == "ws":
        stream = {
            "network": "ws",
            "security": "none",
            "wsSettings": {"path": "/magichttp", "host": "en.wikipedia.org"},
            "sockopt": {"tcpKeepAliveInterval": 20, "tcpNoDelay": True},
        }
    else:
        stream = {
            "network": "tcp",
            "security": "none",
            "sockopt": {"tcpKeepAliveInterval": 20, "tcpNoDelay": True},
        }

    return {
        "log": {"loglevel": "warning"},
        "dns": {"queryStrategy": "UseIPv4", "servers": ["1.1.1.1", "8.8.8.8"]},
        "inbounds": [
            {
                "tag": "socks-in",
                "listen": "127.0.0.1",
                "port": 10808,
                "protocol": "socks",
                "settings": {"auth": "noauth", "udp": True},
                "sniffing": {
                    "enabled": True,
                    "destOverride": ["http", "tls", "quic"],
                    "routeOnly": True,
                },
            }
        ],
        "outbounds": [
            {
                "tag": "proxy",
                "protocol": "vless",
                "settings": {
                    "vnext": [
                        {
                            "address": "109.107.38.250",
                            "port": 80,
                            "users": [
                                {
                                    "id": "11111111-2222-3333-4444-555555555555",
                                    "encryption": "none",
                                }
                            ],
                        }
                    ]
                },
                "streamSettings": stream,
            },
            {
                "tag": "direct",
                "protocol": "freedom",
                "streamSettings": {"sockopt": {"domainStrategy": "UseIPv4"}},
            },
        ],
        "routing": {
            "domainStrategy": "AsIs",
            "rules": [
                {
                    "type": "field",
                    "ip": ["127.0.0.0/8", "10.0.0.0/8", "172.16.0.0/12", "192.168.0.0/16"],
                    "outboundTag": "direct",
                },
                {"type": "field", "network": "tcp,udp", "outboundTag": "proxy"},
            ],
        },
    }


def main() -> None:
    out_so = Path("app/src/main/jniLibs/arm64-v8a/libxray.so")
    out_so.parent.mkdir(parents=True, exist_ok=True)
    arm32 = Path("app/src/main/jniLibs/armeabi-v7a")
    if arm32.exists():
        shutil.rmtree(arm32)

    headers = {"User-Agent": "HaiderVPN-CI"}
    token = os.environ.get("GH_TOKEN", "").strip()
    if token:
        headers["Authorization"] = f"Bearer {token}"

    req = urllib.request.Request(
        "https://api.github.com/repos/XTLS/Xray-core/releases/latest",
        headers=headers,
    )
    with urllib.request.urlopen(req, timeout=30) as resp:
        rel = json.loads(resp.read().decode("utf-8"))

    tag = rel.get("tag_name", "unknown")
    assets = {a["name"]: a["browser_download_url"] for a in rel.get("assets", [])}
    print(f"Xray-core release: {tag}")

    dl_dir = Path("/tmp/xray_dl")
    dl_dir.mkdir(parents=True, exist_ok=True)

    for zname, dest in [
        ("Xray-android-arm64-v8a.zip", out_so),
        ("Xray-linux-64.zip", dl_dir / "xray_linux"),
    ]:
        url = assets.get(zname)
        if not url:
            raise RuntimeError(f"Missing asset {zname} in {tag}")
        zp = dl_dir / zname
        urllib.request.urlretrieve(url, zp)
        with zipfile.ZipFile(zp, "r") as zf:
            with zf.open("xray") as src, open(dest, "wb") as dst:
                dst.write(src.read())
        os.chmod(dest, 0o755)
        print(f"Extracted {dest} ({dest.stat().st_size} bytes)")

    xray_linux = str(dl_dir / "xray_linux")
    for mode in ("xhttp", "ws", "tcp"):
        cfg_p = dl_dir / f"test_{mode}.json"
        cfg_p.write_text(json.dumps(make_test_config(mode), indent=2), encoding="utf-8")
        res = subprocess.run([xray_linux, "run", "-test", "-c", str(cfg_p)], capture_output=True, text=True)
        print(f"--- Xray -test [{mode}] rc={res.returncode} ---")
        print(res.stdout.strip())
        if res.stderr.strip():
            print(res.stderr.strip())
        if res.returncode != 0:
            raise RuntimeError(f"Xray rejected {mode} client config!")


if __name__ == "__main__":
    main()
