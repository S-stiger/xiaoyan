"""
把自有标注画面合并进已整理好的数据集（prepare_public.py 的输出）。

在 Colab 中：先用 files.upload() 上传自有数据 zip（含 images/ 与 labels/），再运行本文件。

自有 zip 解压后需能被识别为下列两种结构之一（脚本自动检测）：
  A) own/images/train/*.jpg + own/labels/train/*.txt  （Roboflow 导出结构）
  B) own/train/images/*.jpg + own/train/labels/*.txt  （YOLO 常见结构）
  val / valid 目录同理。

合并后按 8:2 重新划分 train / val，图片与标签同名配对，自有文件加 own_ 前缀避免与公开数据重名。
标签类别统一为 0（baby）。
"""

import random
import re
import shutil
import zipfile
from pathlib import Path

# ==== 按需修改这里 ====
OWN_ZIP_GLOB = "own*.zip"          # 自有数据 zip 的匹配规则；本地可填具体路径
DATASET = Path("/content/dataset") # prepare_public.py 的输出目录
TRAIN_RATIO = 0.8                  # 自有数据划分给 train 的比例，其余给 val
SEED = 2026                        # 固定随机种子，保证每次划分一致
# ======================


def _collect_pairs(base):
    """自动检测两种目录结构，返回 (图片路径, 标签路径) 列表。"""
    found = []
    # 结构 A：images/<split> + labels/<split>
    for split in ("train", "val", "valid"):
        img_dir = base / "images" / split
        lb_dir = base / "labels" / split
        if img_dir.exists() and lb_dir.exists():
            for img in img_dir.glob("*"):
                if img.suffix.lower() not in (".jpg", ".jpeg", ".png"):
                    continue
                lb = lb_dir / (img.stem + ".txt")
                if lb.exists():
                    found.append((img, lb))
    if found:
        return found
    # 结构 B：<split>/images + <split>/labels
    for split in ("train", "val", "valid"):
        img_dir = base / split / "images"
        lb_dir = base / split / "labels"
        if img_dir.exists() and lb_dir.exists():
            for img in img_dir.glob("*"):
                if img.suffix.lower() not in (".jpg", ".jpeg", ".png"):
                    continue
                lb = lb_dir / (img.stem + ".txt")
                if lb.exists():
                    found.append((img, lb))
    return found


def _find_key(text, key, default):
    m = re.search(rf"^{key}\s*:\s*(\S+)", text, re.M)
    return m.group(1) if m else default


def _relative(path):
    while path.startswith("../") or path.startswith("./"):
        path = path[3:] if path.startswith("../") else path[2:]
    return path


def main():
    zips = sorted(Path("/content").glob(OWN_ZIP_GLOB))
    if not zips:
        raise SystemExit(f"没有找到 {OWN_ZIP_GLOB}：请先上传自有数据 zip")
    own_zip = zips[0]
    print(f"使用自有数据: {own_zip.name}")

    own = Path("/content/own")
    if own.exists():
        shutil.rmtree(own)
    with zipfile.ZipFile(own_zip) as z:
        z.extractall(own)

    pairs = _collect_pairs(own)
    if not pairs:
        raise SystemExit("未找到配对的图片与标签，请检查 zip 目录结构（见本文件说明）")
    random.seed(SEED)
    random.shuffle(pairs)
    print(f"找到 {len(pairs)} 张自有标注图")

    cfg = (DATASET / "data.yaml").read_text(encoding="utf-8")
    train_rel = _relative(_find_key(cfg, "train", "train/images"))
    val_rel = _relative(_find_key(cfg, "val", "valid/images"))

    n_train = int(len(pairs) * TRAIN_RATIO)
    groups = [("train", pairs[:n_train], train_rel), ("val", pairs[n_train:], val_rel)]

    for split, items, rel in groups:
        img_dst = DATASET / rel
        lb_dst = img_dst.parent / "labels"
        img_dst.mkdir(parents=True, exist_ok=True)
        lb_dst.mkdir(parents=True, exist_ok=True)
        for i, (img, lb) in enumerate(items):
            name = f"own_{i:04d}"
            shutil.copy2(img, img_dst / (name + img.suffix.lower()))
            # 标签类别统一为 0，只保留前 5 列
            keep = []
            for raw in lb.read_text(encoding="utf-8").splitlines():
                parts = raw.strip().split()
                if len(parts) < 5:
                    continue
                parts[0] = "0"
                keep.append(" ".join(parts[:5]))
            (lb_dst / (name + ".txt")).write_text(
                "\n".join(keep) + ("\n" if keep else ""), encoding="utf-8"
            )
        print(f"{split}: 合并 {len(items)} 张 -> {img_dst}")

    print("合并完成。data.yaml 无需改动（路径未变）。下一步运行训练单元格。")


if __name__ == "__main__":
    main()
