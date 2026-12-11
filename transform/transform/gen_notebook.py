"""
生成 Colab 训练 notebook：train_baby.ipynb。

要改训练步骤时，改下面 CELLS 里的内容，然后运行：
  python transform/transform/gen_notebook.py

生成后用 Colab 打开 train_baby.ipynb，从上到下依次运行即可。
数据准备逻辑在这里内联了一份，所以只需要上传 notebook，不必额外上传 .py 文件。
"""

import json
from pathlib import Path

OUT = Path(__file__).with_name("train_baby.ipynb")

CELLS = [
    ("md", r"""# 婴儿检测模型训练 · Colab 一键流程

训练单类别 `baby` 的 YOLO11n，导出 ONNX 供服务端使用。按顺序运行下面每个单元格。

- 全程约 30~60 分钟（不含上传下载）
- 运行前：菜单 **运行时 → 更改运行时类型 → T4 GPU**
- 需要的数据：从 Roboflow 下载的婴儿脸 zip（公开数据打底）；自有画面可选

流程：安装依赖 → 上传公开数据 → 整理标签 → （可选）合并自有数据 → 训练 → 看效果 → 导出 → 验证 → 下载
"""),

    ("code", r"""!pip install -q ultralytics onnxruntime
from ultralytics import YOLO
import torch
print('GPU:', torch.cuda.get_device_name(0) if torch.cuda.is_available() else '未启用，请检查是否选了 T4 GPU')"""),

    ("md", r"""## 1. 上传公开数据集

选从 Roboflow 下载的 zip（YOLOv11 格式，约 1 万张）。上传后会自动整理成单类别 `baby`。
"""),

    ("code", r"""from google.colab import files
files.upload()   # 选择 Roboflow 下载的 zip"""),

    ("code", r"""# 整理公开数据：解压 -> 标签统一成 baby(0) -> 重写 data.yaml -> 放到 /content/dataset
import re, shutil, zipfile
from pathlib import Path

zip_path = sorted(Path('/content').glob('*.zip'))[0]
unpack = Path('/content/unpacked')
if unpack.exists():
    shutil.rmtree(unpack)
with zipfile.ZipFile(zip_path) as z:
    z.extractall(unpack)

data_yaml = next(unpack.rglob('data.yaml'))
root = data_yaml.parent

n_files = n_boxes = 0
for txt in root.glob('**/labels/*.txt'):
    keep = []
    for raw in txt.read_text(encoding='utf-8').splitlines():
        parts = raw.strip().split()
        if len(parts) < 5:
            continue
        parts[0] = '0'
        keep.append(' '.join(parts[:5]))
        n_boxes += 1
    txt.write_text('\n'.join(keep) + ('\n' if keep else ''), encoding='utf-8')
    n_files += 1

original = data_yaml.read_text(encoding='utf-8')
def find(k, d):
    m = re.search(rf'^{k}\s*:\s*(\S+)', original, re.M)
    return m.group(1) if m else d
def rel(p):
    while p.startswith('../') or p.startswith('./'):
        p = p[3:] if p.startswith('../') else p[2:]
    return p
train_rel = rel(find('train', 'train/images'))
val_rel = rel(find('val', 'valid/images'))
data_yaml.write_text(
    f'path: /content/dataset\ntrain: {train_rel}\nval: {val_rel}\nnc: 1\nnames: [baby]\n',
    encoding='utf-8')

target = Path('/content/dataset')
if target.exists():
    shutil.rmtree(target)
root.rename(target)
print(f'公开数据完成：{n_files} 个标签文件，{n_boxes} 个框')
print('train 图片数:', len(list((target / train_rel).glob('*'))))
print('val 图片数:', len(list((target / val_rel).glob('*'))))"""),

    ("md", r"""## 2.（可选）合并自有画面

有自己标注的 100~200 张真实画面时，才运行下面两格；没有就跳过。

自有 zip 内需为 `images/train + labels/train`（或 `train/images + train/labels`）结构，val/valid 同理。文件名以 `own` 开头，例如 `own.zip`。
"""),

    ("code", r"""files.upload()   # 选择自有数据 zip，文件名建议 own.zip"""),

    ("code", r"""# 合并自有数据到 train/val，按 8:2 划分，标签统一成 baby(0)
import random, re, shutil, zipfile
from pathlib import Path

DATASET = Path('/content/dataset')

def collect(base):
    found = []
    for split in ('train', 'val', 'valid'):
        imgs, lbs = base / 'images' / split, base / 'labels' / split
        if imgs.exists() and lbs.exists():
            for img in imgs.glob('*'):
                if img.suffix.lower() in ('.jpg', '.jpeg', '.png') and (lbs / (img.stem + '.txt')).exists():
                    found.append((img, lbs / (img.stem + '.txt')))
    if found:
        return found
    for split in ('train', 'val', 'valid'):
        imgs, lbs = base / split / 'images', base / split / 'labels'
        if imgs.exists() and lbs.exists():
            for img in imgs.glob('*'):
                if img.suffix.lower() in ('.jpg', '.jpeg', '.png') and (lbs / (img.stem + '.txt')).exists():
                    found.append((img, lbs / (img.stem + '.txt')))
    return found

own_zip = sorted(Path('/content').glob('own*.zip'))[0]
own = Path('/content/own')
if own.exists():
    shutil.rmtree(own)
with zipfile.ZipFile(own_zip) as z:
    z.extractall(own)

pairs = collect(own)
random.seed(2026)
random.shuffle(pairs)

cfg = (DATASET / 'data.yaml').read_text(encoding='utf-8')
def key(k, d):
    m = re.search(rf'^{k}\s*:\s*(\S+)', cfg, re.M)
    return m.group(1) if m else d
def rel(p):
    while p.startswith('../') or p.startswith('./'):
        p = p[3:] if p.startswith('../') else p[2:]
    return p

n_train = int(len(pairs) * 0.8)
for split, items, r in [('train', pairs[:n_train], rel(key('train', 'train/images'))),
                        ('val', pairs[n_train:], rel(key('val', 'valid/images')))]:
    img_dir, lb_dir = DATASET / r, (DATASET / r).parent / 'labels'
    img_dir.mkdir(parents=True, exist_ok=True)
    lb_dir.mkdir(parents=True, exist_ok=True)
    for i, (img, lb) in enumerate(items):
        name = f'own_{i:04d}'
        shutil.copy2(img, img_dir / (name + img.suffix.lower()))
        keep = []
        for raw in lb.read_text(encoding='utf-8').splitlines():
            parts = raw.strip().split()
            if len(parts) < 5:
                continue
            parts[0] = '0'
            keep.append(' '.join(parts[:5]))
        (lb_dir / (name + '.txt')).write_text('\n'.join(keep) + ('\n' if keep else ''), encoding='utf-8')
    print(f'{split}: 合并 {len(items)} 张')
print('合并完成')"""),

    ("md", r"""## 3. 训练

官方预训练权重微调，150 轮。看到 `best` 字样表示最好权重已保存，别提前中断。
"""),

    ("code", r"""model = YOLO('yolo11n.pt')
model.train(
    data='/content/dataset/data.yaml',
    epochs=150,
    imgsz=640,
    batch=16,
    device=0,
    mosaic=1.0,
    copy_paste=0.1,
    project='/content/runs',
    name='baby',
)"""),

    ("md", r"""## 4. 看效果

先用验证集指标 + 一张没参与训练的真实监控截图试跑。正脸 / 侧脸 / 只露脸三类都要能框出来才算过关。
"""),

    ("code", r"""from IPython.display import Image, display
metrics = model.val()
print('mAP50:', metrics.box.map50)
files.upload()   # 选一张没训练过的真实截图，如 test.jpg
tests = list(Path('/content').glob('test*.jpg')) + list(Path('/content').glob('test*.png'))
if tests:
    result = model(str(tests[0]), conf=0.5)
    out = result[0].save(filename='/content/out.jpg')
    display(Image(filename=str(out)))
else:
    print('没上传测试图，跳过可视化')"""),

    ("md", r"""## 5. 导出 ONNX

固定输入 640、FP32，与后端配置保持一致。
"""),

    ("code", r"""model.export(format='onnx', imgsz=640, opset=17, simplify=True, dynamic=False, half=False)"""),

    ("md", r"""## 6. 验证并下载

确认模型能被 ONNX Runtime 加载、输入输出维度正常，再下载。
"""),

    ("code", r"""import numpy as np, onnxruntime as ort
mp = Path('/content/runs/baby/weights/best.onnx')
sess = ort.InferenceSession(str(mp), providers=['CPUExecutionProvider'])
ins, outs = sess.get_inputs(), sess.get_outputs()
for i in ins:
    print('输入', i.name, i.shape, i.type)
for o in outs:
    print('输出', o.name, o.shape, o.type)
shape = [int(x) if isinstance(x, int) else 1 for x in ins[0].shape]
res = sess.run([o.name for o in outs], {ins[0].name: np.zeros(shape, dtype=np.float32)})
print('试推理输出 shape:', res[0].shape)
print('验证通过')"""),

    ("code", r"""files.download('/content/runs/baby/weights/best.onnx')   # 下载后改名为 baby.onnx，放进部署包 bin/"""),
]


def build():
    cells = []
    for kind, src in CELLS:
        lines = src.split("\n")
        source = [line + "\n" for line in lines[:-1]] + ([lines[-1]] if lines[-1] else [])
        if kind == "md":
            cells.append({"cell_type": "markdown", "metadata": {}, "source": source})
        else:
            cells.append({"cell_type": "code", "execution_count": None, "metadata": {},
                          "outputs": [], "source": source})
    nb = {
        "cells": cells,
        "metadata": {
            "kernelspec": {"display_name": "Python 3", "language": "python", "name": "python3"},
            "language_info": {"name": "python", "version": "3.10"},
        },
        "nbformat": 4,
        "nbformat_minor": 5,
    }
    OUT.write_text(json.dumps(nb, ensure_ascii=False, indent=1), encoding="utf-8")
    print(f"已生成: {OUT}（{len(cells)} 个单元格）")


if __name__ == "__main__":
    build()
