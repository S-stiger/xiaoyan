"""
本地数据准备：解压公开数据集 + 合并自有标注 -> 单类别 baby 数据集。

用法：
  1. 在本文件同目录建 data/ 文件夹
  2. 放入从 Roboflow 下载的 zip：infant-face-detection.zip
  3. （可选）放入自有标注 zip，文件名以 own 开头，如 own.zip
  4. 运行 python prepare_data.py

输出目录 datasets/baby/，结构：
  data.yaml
  train/images/*.jpg + train/labels/*.txt
  val/images/*.jpg   + val/labels/*.txt

标签统一为单类别 baby(0)：face / head_down 两类都并成 0。
"""

import random
import shutil
import zipfile
from pathlib import Path

# ==== 按需修改这里 ====
BASE = Path(__file__).resolve().parent
DATA_DIR = BASE / "data"                 # 放 zip 的目录
WORK = BASE / "_unpack"                  # 临时解压目录
OUT = BASE / "datasets" / "baby"         # 输出数据集目录
TRAIN_RATIO = 0.8                        # 划分给 train 的比例
SEED = 2026
# ======================

IMAGE_EXT = (".jpg", ".jpeg", ".png")


def collect_pairs(base):
    """递归扫描目录，收集 (图片, 同名标签) 配对，兼容常见目录结构。"""
    pairs = []
    for img in base.rglob("*"):
        if img.suffix.lower() not in IMAGE_EXT:
            continue
        candidates = [img.with_suffix(".txt")]
        # 兼容 images/xxx.jpg 与 labels/xxx.txt 分开放的结构
        if "images" in img.parts:
            parts = list(img.parts)
            parts[parts.index("images")] = "labels"
            candidates.append(Path(*parts).with_suffix(".txt"))
        for lb in candidates:
            if lb.is_file():
                pairs.append((img, lb))
                break
    return pairs


def write_label(src, dst):
    """标签统一成 baby(0)，只保留前 5 列（class x y w h）。"""
    keep = []
    for raw in src.read_text(encoding="utf-8").splitlines():
        parts = raw.strip().split()
        if len(parts) < 5:
            continue
        parts[0] = "0"
        keep.append(" ".join(parts[:5]))
    dst.write_text("\n".join(keep) + ("\n" if keep else ""), encoding="utf-8")


def unpack(zip_path, dest):
    """只解压 images/labels，并把长文件名换成短编号。

    Roboflow 的图片名可能长达 200+ 字符，Windows 260 路径限制下直接
    extractall 会报 FileNotFoundError；这里展平目录 + 短名规避。
    图片与同名标签用同一个编号，配对关系保持不变。
    """
    if dest.exists():
        shutil.rmtree(dest)
    dest.mkdir(parents=True, exist_ok=True)
    with zipfile.ZipFile(zip_path) as z:
        members = []
        ids = {}
        for info in z.infolist():
            parts = info.filename.replace("\\", "/").split("/")
            if len(parts) < 3 or parts[-2] not in ("images", "labels"):
                continue
            folder = parts[-2]
            ext = Path(parts[-1]).suffix.lower()
            if folder == "images" and ext not in IMAGE_EXT:
                continue
            if folder == "labels" and ext != ".txt":
                continue
            stem = Path(parts[-1]).stem
            if stem not in ids:
                ids[stem] = f"{len(ids):05d}"
            members.append((info, folder, ids[stem] + ext))

        for info, folder, short_name in members:
            target = dest / folder / short_name
            target.parent.mkdir(parents=True, exist_ok=True)
            with z.open(info) as src, open(target, "wb") as out:
                shutil.copyfileobj(src, out)


def main():
    if not DATA_DIR.is_dir():
        DATA_DIR.mkdir(parents=True)
        raise SystemExit(f"已创建 {DATA_DIR}，请把 zip 放进去后重新运行")

    zips = sorted(DATA_DIR.glob("*.zip"))
    if not zips:
        raise SystemExit(f"{DATA_DIR} 里没有 zip")

    public_zips = [z for z in zips if not z.name.lower().startswith("own")]
    own_zips = [z for z in zips if z.name.lower().startswith("own")]
    if not public_zips:
        raise SystemExit("没找到公开数据 zip（Roboflow 那个，文件名不要以 own 开头）")

    pairs = []
    for z in public_zips:
        dest = WORK / ("public_" + z.stem)
        unpack(z, dest)
        got = collect_pairs(dest)
        print(f"公开数据 {z.name}: {len(got)} 张")
        pairs += [("public", img, lb) for img, lb in got]
    for z in own_zips:
        dest = WORK / ("own_" + z.stem)
        unpack(z, dest)
        got = collect_pairs(dest)
        print(f"自有数据 {z.name}: {len(got)} 张")
        pairs += [("own", img, lb) for img, lb in got]

    if not pairs:
        raise SystemExit("没找到配对的图片与标签，请检查 zip 目录结构")

    random.seed(SEED)
    random.shuffle(pairs)
    n_train = int(len(pairs) * TRAIN_RATIO)
    groups = [("train", pairs[:n_train]), ("val", pairs[n_train:])]

    if OUT.exists():
        shutil.rmtree(OUT)
    for split, items in groups:
        img_dir = OUT / split / "images"
        lb_dir = OUT / split / "labels"
        img_dir.mkdir(parents=True, exist_ok=True)
        lb_dir.mkdir(parents=True, exist_ok=True)
        for i, (source, img, lb) in enumerate(items):
            name = f"{source}_{i:05d}"
            shutil.copy2(img, img_dir / (name + img.suffix.lower()))
            write_label(lb, lb_dir / (name + ".txt"))
        print(f"{split}: {len(items)} 张 -> {img_dir}")

    # 不写 path 字段：Ultralytics 新版会把相对 path 按「当前工作目录」解析，
    # 导致从别处启动时找不到图。省略后它自动用 data.yaml 所在目录，可移植且不挑启动位置。
    (OUT / "data.yaml").write_text(
        "train: train/images\nval: val/images\nnc: 1\nnames: ['baby']\n",
        encoding="utf-8",
    )
    print(f"\n完成：共 {len(pairs)} 张，data.yaml 在 {OUT / 'data.yaml'}")
    print("下一步：python train.py")


if __name__ == "__main__":
    main()
