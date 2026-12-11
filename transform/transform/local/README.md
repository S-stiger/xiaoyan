# 本地训练

这套脚本用于**把整个 `local/` 目录拷到一台电脑上运行**，全程本地、不依赖 Colab、不上传数据。

程序自动选择设备：**有 NVIDIA 独显就用 GPU（快），没有就用 CPU（慢但能跑）**，不用改代码。当前这台机器只有 Intel 集显，会走 CPU；想快点就换到有独显的机器。

## 当前进度（2026-12-10）

- 公开数据集已下载并整理完成：`data/infant-face-detection.zip`（原文件名 `Infant Face Detection.v54-face_0-head_down_1_v2_320x320.yolov11.zip`，153.9 MB，10261 张）。
- 标签已统一成单类别 `baby`(0)，输出 `datasets/baby/`：**train 8208 张 / val 2053 张**，`data.yaml` 用相对路径，拷到任何机器都能用。
- **下一步只需要**：把整个 `local/` 目录拷到目标机器 → `python setup.py` → `python train.py`。
- 想补自有画面：把标注好的 zip 命名为 `own.zip` 放进 `data/`，重跑一次 `python prepare_data.py` 即可。

## 目标机器要求

- Windows 或 Linux；**有 NVIDIA 独显更好**（RTX 2060 及以上，几小时跑完），没有也能用 CPU（1 万张约数天，先调小 EPOCHS 跑通流程）
- 用 GPU 时驱动要装好（`nvidia-smi` 能跑出显卡信息）；纯 CPU 无需显卡
- Python 3.10 或 3.11（3.13 较新，个别 wheel 可能缺失）
- 能联网装 pip 包（首次装 PyTorch 包较大）

## 步骤

### 1. 拷贝目录

把整个 `local/` 文件夹拷到目标机器，例如 `D:\baby-train\local\`。

### 2. 准备数据

在本目录新建一个 `data/` 文件夹，放入两个 zip：

| 文件 | 来源 | 是否必须 |
|---|---|---|
| `infant-face-detection.zip` | Roboflow 下载（YOLOv11 格式），**已放好** | 必须 |
| `own.zip` | 自有标注画面，文件名以 `own` 开头 | 可选 |

自有画面怎么来：从监控留存 MP4 抽帧（`extract_frames.py`），挑 100~200 张补侧脸/只露脸/夜间，用 Roboflow 标注后导出 YOLO 格式的 zip。

### 3. 装环境（只需一次）

```bash
python setup.py
```

脚本会自动检测：有 NVIDIA 驱动就装 GPU 版 PyTorch，没有才装 CPU 版。安装源按驱动 CUDA 版本自动选：**13.x → cu130，12.x → cu126，11.8+ → cu118**，兼容新旧两种 `nvidia-smi` 输出格式（新驱动写 `CUDA UMD Version`，旧驱动写 `CUDA Version`）。看到 `CUDA 可用: True` + GPU 名称，或 `CUDA 可用: False` + 设备 `CPU`，都算成功。

> **显卡明明有却装成 CPU 版？** 先跑 `nvidia-smi` 确认能列出 GPU。若之前误装了 CPU 版（`torch 2.14.1+cpu`），卸载重装即可：
> ```bash
> pip uninstall torch torchvision -y
> python setup.py
> ```
> 显存小（4GB 左右）的训练时把 `train.py` 里的 `BATCH` 改成 8 或 4。

### 4. 准备数据集

```bash
python prepare_data.py
```

它会自动解压 zip、把 `face` / `head_down` 两类标签统一成 `baby`(0)、合并自有数据、按 8:2 划分 train/val，输出到 `datasets/baby/`。**本机已经跑过一次，结果已就绪**；只有新增 `own.zip` 后才需要重跑。

脚本会把 Roboflow 的长文件名/多层目录展平成短编号，规避 Windows 260 字符路径限制（这套数据里有 203 字符的文件名，直接解压会失败）。

### 5. 训练并导出

```bash
python train.py
```

- **当前 `train.py` 里 `EPOCHS = 1` 是冒烟测试值，正式训练前改回 100~150**（1 轮的模型没有实用价值）
- 设备自动选择：有 GPU 用 `device=0`，没有用 `device=cpu`（启动时打印当前设备）
- 单卡 RTX 3060 级别约 1~3 小时；纯 CPU 很慢（1 轮约 50 分钟），正式训练建议换独显机器
- 输出 `baby.onnx`（本目录）和 `runs/baby/weights/best.onnx`
- **绘图已关闭**（`plots=False`）：不会生成 `val_batch*.jpg` / `PR_curve.png`，也不再重复跑一次 `model.val()`。这既避免了某些环境下写图线程报 `FileNotFoundError` 导致训练白跑，也省时间；不影响 mAP 与权重。用 `exist_ok=True` 固定写 `runs/baby`，不再删目录。

### 6. 部署

把 `baby.onnx` 拷到部署包 `bin/` 目录，配置：

```yaml
xiaoyan:
  monitor:
    baby:
      enabled: true
      model-path: ./bin/baby.onnx
      imgsz: 640        # 必须与 train.py 里的 IMGSZ 一致
```

## 文件说明

| 文件 | 作用 |
|---|---|
| `setup.py` | 检测 CUDA 并安装训练环境 |
| `prepare_data.py` | 解压 + 标签统一 + 合并自有数据 + 划分 train/val |
| `train.py` | 训练 + 导出 ONNX + 验证 |
| `data/` | 放 zip 的目录（自建） |
| `datasets/baby/` | 准备好的数据集（脚本产出） |
| `runs/baby/` | 训练产物（脚本产出） |

## 常见问题

- **`nvidia-smi` 找不到**：正常，脚本会自动走 CPU 训练；想要 GPU 就需要装驱动 + 独显。
- **CUDA 可用但训练报显存不足**：把 `train.py` 的 `BATCH` 调小到 8 或 4。
- **CPU 训练太慢**：属正常现象；把 `EPOCHS` 调到 30、`BATCH` 调到 8 先看效果，或换独显机器。
- **安装 PyTorch 很慢 / 失败**：换成国内镜像，或手动按 `setup.py` 里打印的 pip 命令装。
- **侧脸漏检**：补侧脸样本到 `own.zip` 重新从步骤 4 开始；数据质量比轮数更重要。
