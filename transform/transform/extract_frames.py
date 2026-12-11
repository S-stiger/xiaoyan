"""
从监控留存 MP4 抽帧，生成自有训练样本（本地运行，不依赖训练环境）。

项目已开启留存，MP4 路径为：
  monitor-archive/{设备编号}/{日期}/{小时}.mp4

用法（在部署包根目录执行，ffmpeg 用自带的 bin/ffmpeg）：
  python transform/transform/extract_frames.py monitor-archive/phone-XXXXXXXX/2026-12-10/13.mp4 frames
  python transform/transform/extract_frames.py <单个MP4或整个目录> <输出目录> [--interval 5] [--ffmpeg ./bin/ffmpeg]

说明：
  --interval 每隔多少秒抽一帧，默认 5；婴儿动得多的时段可改 2
  输出目录按「设备/日期/小时」分文件夹，方便你挑图
  抽完后人工挑掉模糊、重复、无婴儿的图，再拿去标注
"""

import argparse
import subprocess
import sys
from pathlib import Path


def find_ffmpeg(explicit):
    if explicit:
        return explicit
    # 优先用部署包自带的 ffmpeg
    for candidate in (Path("./bin/ffmpeg"), Path("bin/ffmpeg.exe"), Path("./ffmpeg")):
        if candidate.exists():
            return str(candidate)
    return "ffmpeg"  # 退回系统 PATH


def iter_mp4(source):
    p = Path(source)
    if p.is_file():
        yield p
    elif p.is_dir():
        yield from sorted(p.rglob("*.mp4"))


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("source", help="单个 MP4 文件或包含 MP4 的目录")
    ap.add_argument("output", help="抽帧输出目录")
    ap.add_argument("--interval", type=int, default=5, help="每隔 N 秒抽一帧，默认 5")
    ap.add_argument("--ffmpeg", default=None, help="ffmpeg 路径，默认自动找 bin/ffmpeg")
    args = ap.parse_args()

    ffmpeg = find_ffmpeg(args.ffmpeg)
    out_root = Path(args.output)
    out_root.mkdir(parents=True, exist_ok=True)

    total = 0
    for mp4 in iter_mp4(args.source):
        # 用相对路径建子目录，避免不同时段的帧混在一起
        sub = out_root / mp4.stem
        sub.mkdir(parents=True, exist_ok=True)
        cmd = [
            ffmpeg, "-y", "-i", str(mp4),
            "-vf", f"fps=1/{args.interval}",
            "-q:v", "2",
            str(sub / "%04d.jpg"),
        ]
        print(f"抽帧: {mp4} -> {sub}")
        r = subprocess.run(cmd, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE)
        if r.returncode != 0:
            print(f"  跳过（ffmpeg 报错）: {r.stderr.decode('utf-8', 'ignore')[-200:]}", file=sys.stderr)
            continue
        count = len(list(sub.glob("*.jpg")))
        total += count
        print(f"  得到 {count} 帧")

    print(f"完成：共 {total} 帧，输出在 {out_root}")
    print("下一步：挑掉模糊 / 重复 / 无婴儿的图，补 100~200 张，再拿去标注。")


if __name__ == "__main__":
    main()
