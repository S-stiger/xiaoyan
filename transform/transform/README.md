# 婴儿看护模型训练项目

训练一个单类别 `baby` 的 YOLO11n 检测模型，导出 ONNX 后放进部署包 `bin/baby.onnx`，供服务端 `BabyDetector` 使用。

设计稿见 `docs/backend/08-婴儿看护-识别与活动检测设计.md`。本目录只放训练相关代码，服务端与 H5 代码不在这里。

**两种训练方式，二选一：**
- **有 NVIDIA 独显的机器** → 用 `local/` 目录，全程本地训练，见 `local/README.md`
- **没有独显** → 用本目录的 `train_baby.ipynb` 走 Colab 免费 T4 GPU（即下方默认流程）

## 文件清单

| 文件 | 作用 |
|---|---|
| `README.md` | 本说明与完整步骤 |
| `train_baby.ipynb` | **Colab 主流程**，上传后从上到下跑完即得 `best.onnx` |
| `gen_notebook.py` | 生成上面 notebook 的脚本；要改训练步骤就改它再运行 |
| `prepare_public.py` | 整理 Roboflow 公开数据集：标签统一成 `baby`(0) |
| `merge_own.py` | 合并自有标注画面，8:2 重划分 train/val |
| `extract_frames.py` | 从监控留存 MP4 抽帧，生成自有训练样本（本地跑） |
| `verify_onnx.py` | 导出后验证模型能被 ONNX Runtime 加载 |

> notebook 已内联数据准备逻辑，**只需要上传 `train_baby.ipynb`** 就能跑完整流程；`.py` 文件供本地单独使用或阅读。

## 完整步骤

### 第 1 步：下载公开数据集打底

打开 <https://universe.roboflow.com/infant-respiration/infant-face-detection/dataset/54>
→ Download → 选格式 **YOLOv11** → Download ZIP。约 1 万张，CC BY 4.0。

**这份数据已经下载好并整理完成**（走 `local/` 本地训练路线）：`local/data/infant-face-detection.zip`，标签统一后输出在 `local/datasets/baby/`。下面的 Colab 流程只在改用云端训练时才需要重新上传。

它有两套标签 `face`(正脸) 和 `head_down`（低头/趴睡/只露脸），脚本会把两类都并成 `baby`。

### 第 2 步：准备自有画面（补 100~200 张）

公开数据负责「认识婴儿脸」，自有画面负责「适配你家监控的俯拍视角、被子、光线」，这步不能省。

从服务端留存 MP4 抽帧（部署包根目录执行）：

```bash
python transform/transform/extract_frames.py \
  monitor-archive/phone-XXXXXXXX/2026-12-10/13.mp4 frames --interval 5
```

- `monitor-archive/{设备编号}/{日期}/{小时}.mp4` 是留存文件的实际路径，按你的设备替换。
- `--interval 5` 表示每 5 秒抽 1 帧；动得多的时段改 `2`。
- 从输出的图片里挑出**侧脸、只露脸、夜间**画面共 100~200 张，删掉模糊、重复、没婴儿的。

### 第 3 步：标注自有画面

用 Roboflow 网页（零安装，推荐）或 X-AnyLabeling 标注：

- 类别**只有一个**：`baby`
- 只框能看见的头脸，不脑补被遮挡部分
- 正脸框脸、侧脸连耳朵后脑一起框、只露脸只框脸
- 准备 10~15 张没有婴儿的图，**不画任何框**（负样本，降误报）
- 导出 YOLO 格式，得到 `images/` 与 `labels/`，压成 `own.zip`

### 第 4 步：Colab 训练

1. 打开 <https://colab.research.google.com>，上传 `train_baby.ipynb`
2. 菜单 **运行时 → 更改运行时类型 → 硬件加速器选 T4 GPU → 保存**
3. 从上到下依次运行单元格：
   - 上传公开数据 zip → 单元格自动整理标签
   - （可选）上传 `own.zip` → 单元格自动合并
   - 训练 150 轮 → 看 mAP50 与真实截图试跑 → 导出 ONNX → 验证 → 下载
4. 下载得到 `best.onnx`，改名为 `baby.onnx`

> Colab 免费版连续运行约 90 分钟会回收，150 轮一般 30~60 分钟能跑完；训练时保持页面开着，别提前中断。

### 第 5 步：部署

把 `baby.onnx` 放进部署包 `bin/`（与 ffmpeg 并列），配置：

```yaml
xiaoyan:
  monitor:
    baby:
      enabled: true
      model-path: ./bin/baby.onnx
      imgsz: 640        # 必须与导出时一致
```

### 第 6 步：验收

用没参与训练的真实监控截图试跑：正脸 / 侧脸 / 只露脸三类都能框出来；安静保持静止、手动动被子能在 1~2 秒内判定有动作。侧脸漏检就补侧脸样本重新微调。

## 单独使用脚本

```bash
# 整理公开数据（Colab 里用 notebook 即可；本地跑改脚本顶部路径）
python transform/transform/prepare_public.py

# 合并自有数据
python transform/transform/merge_own.py

# 验证导出的 ONNX（需 pip install onnxruntime numpy）
python transform/transform/verify_onnx.py

# 重新生成 notebook（改了训练步骤后）
python transform/transform/gen_notebook.py
```

## 注意

- **模型准不准八成取决于数据**，侧脸和只露脸的样本质量是硬要求，代码救不回来。
- 不识别具体动作、不做呼吸监测、不区分大人婴儿；只做「有没有婴儿 + 动还是静」的状态提示。
- 模型在本地服务器推理，画面不上传外部 API。
