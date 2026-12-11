"""
整理 Roboflow 下载的婴儿脸公开数据集，统一成单类别 baby 数据集。

在 Colab 中：先用 files.upload() 把 zip 上传到 /content/，再运行本文件。
在本地：把 ZIP_PATH 改成你的 zip 路径，UNPACK / OUTPUT 改成目标目录。

它会做三件事：
  1. 解压 zip，自动定位 data.yaml（兼容 Roboflow 不同的打包层级）
  2. 把所有标签的类别改成 0（face=0 / head_down=1 合并成 baby=0）
  3. 重写 data.yaml 为单类别，并把结果放到 OUTPUT（默认 /content/dataset）

注意：公开的 face / head_down 两套标签在本场景都要算「婴儿」，所以合并是对的。
"""

import re
import shutil
import zipfile
from pathlib import Path

# ==== 按需修改这里 ====
ZIP_PATH = None                    # None = 自动取 /content 下第一个 zip；本地可填 r"D:\data\dataset.zip"
UNPACK = Path("/content/unpacked") # 临时解压目录
OUTPUT = Path("/content/dataset")  # 输出目录（训练脚本固定用这个路径）
# ======================


def _find_key(text, key, default):
    m = re.search(rf"^{key}\s*:\s*(\S+)", text, re.M)
    return m.group(1) if m else default


def _relative(path):
    """去掉 ../ 与 ./ 前缀，返回相对数据集根目录的路径。"""
    while path.startswith("../") or path.startswith("./"):
        path = path[3:] if path.startswith("../") else path[2:]
    return path


def main():
    if ZIP_PATH:
        zip_path = Path(ZIP_PATH)
    else:
        zips = sorted(Path("/content").glob("*.zip"))
        if not zips:
            raise SystemExit("没有找到 zip：请先上传，或设置 ZIP_PATH")
        zip_path = zips[0]
    print(f"使用数据集: {zip_path.name}")

    if UNPACK.exists():
        shutil.rmtree(UNPACK)
    with zipfile.ZipFile(zip_path) as z:
        z.extractall(UNPACK)

    data_yaml = next(UNPACK.rglob("data.yaml"), None)
    if data_yaml is None:
        raise SystemExit("解压后找不到 data.yaml，请确认下载的是 YOLO 格式")
    root = data_yaml.parent

    # 标签类别一律改成 0；顺手只保留前 5 列，丢掉多余字段
    n_files = n_boxes = 0
    for txt in root.glob("**/labels/*.txt"):
        keep = []
        for raw in txt.read_text(encoding="utf-8").splitlines():
            parts = raw.strip().split()
            if len(parts) < 5:
                continue
            parts[0] = "0"
            keep.append(" ".join(parts[:5]))
            n_boxes += 1
        txt.write_text("\n".join(keep) + ("\n" if keep else ""), encoding="utf-8")
        n_files += 1

    # 保留原 data.yaml 里的 train / val 相对路径，只改 path / nc / names
    original = data_yaml.read_text(encoding="utf-8")
    train = _relative(_find_key(original, "train", "train/images"))
    val = _relative(_find_key(original, "val", "valid/images"))
    data_yaml.write_text(
        f"path: {OUTPUT}\ntrain: {train}\nval: {val}\nnc: 1\nnames: [baby]\n",
        encoding="utf-8",
    )

    if OUTPUT.exists():
        shutil.rmtree(OUTPUT)
    root.rename(OUTPUT)

    print(f"完成：{n_files} 个标签文件，{n_boxes} 个框")
    print(f"data.yaml:\n{OUTPUT.joinpath('data.yaml').read_text(encoding='utf-8')}")
    print(f"train 图片数: {len(list((OUTPUT / train).glob('*')))}")
    print(f"val 图片数: {len(list((OUTPUT / val).glob('*')))}")
    print("下一步：若有自有标注数据，运行 merge_own.py 合并。")


if __name__ == "__main__":
    main()
