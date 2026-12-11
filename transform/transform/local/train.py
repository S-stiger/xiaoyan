"""
本地训练：YOLO11n 微调 -> 导出 ONNX -> 验证。

前置：python setup.py 已装好环境，python prepare_data.py 已生成数据集。
用法：python train.py

产出：
  runs/baby/weights/best.onnx   训练导出的模型
  baby.onnx                     复制到本目录的副本，拷到部署包 bin/ 用
"""

from pathlib import Path
import shutil
import subprocess
import sys

BASE = Path(__file__).resolve().parent
DATA_YAML = BASE / "datasets" / "baby" / "data.yaml"
RUNS = BASE / "runs"

# ==== 按需修改这里 ====
EPOCHS = 1        # 训练轮数；数据少可 100
IMGSZ = 640         # 输入尺寸，须与后端 xiaoyan.monitor.baby.imgsz 一致
BATCH = 16          # 显存不够改 8 或 4
# ======================


def verify(model_path):
    """确认导出的 ONNX 能被 ONNX Runtime 加载且能推理。"""
    import numpy as np
    import onnxruntime as ort

    sess = ort.InferenceSession(str(model_path), providers=["CPUExecutionProvider"])
    ins, outs = sess.get_inputs(), sess.get_outputs()
    print("输入:")
    for i in ins:
        print(f"  {i.name} shape={i.shape} type={i.type}")
    print("输出:")
    for o in outs:
        print(f"  {o.name} shape={o.shape} type={o.type}")
    shape = [int(x) if isinstance(x, int) else 1 for x in ins[0].shape]
    res = sess.run([o.name for o in outs], {ins[0].name: np.zeros(shape, dtype=np.float32)})
    print(f"试推理输出 shape: {res[0].shape}")
    print("验证通过：模型可被服务端 ONNX Runtime 加载")


def main():
    if not DATA_YAML.exists():
        raise SystemExit(f"找不到 {DATA_YAML}，请先运行 python prepare_data.py")

    import torch
    use_gpu = torch.cuda.is_available()
    device = 0 if use_gpu else "cpu"
    if use_gpu:
        print("设备：GPU -", torch.cuda.get_device_name(0))
    else:
        print("设备：CPU（未检测到 CUDA GPU，训练会慢很多，请耐心等待）")
    from ultralytics import YOLO

    print(f"训练参数：epochs={EPOCHS} imgsz={IMGSZ} batch={BATCH} device={device}")

    # 保证 runs 目录存在；用 exist_ok=True 固定写 runs/baby，
    # 不再 rmtree 删目录（删目录会让异步绘图线程找不到路径，正是上次报错的根因）
    RUNS.mkdir(parents=True, exist_ok=True)

    model = YOLO("yolo11n.pt")
    model.train(
        data=str(DATA_YAML),
        epochs=EPOCHS,
        imgsz=IMGSZ,
        batch=BATCH,
        # Windows 上默认 8 个 DataLoader worker 会各起独立进程吃内存；
        # validate 阶段连 1.29MiB 都分配不出来就是系统内存被榨干。
        # 设 0 用主进程加载，最稳（GPU 训练略慢一点，但避免崩在收尾）。
        workers=0,
        device=device,
        mosaic=1.0,
        copy_paste=0.1,
        project=str(RUNS),
        name="baby",
        exist_ok=True,
        plots=False,   # CPU 训练关掉可视化：不写 val_batch*.jpg / PR_curve.png，
                       # 既避免绘图线程报 FileNotFoundError，也省时间；不影响权重和 mAP
    )

    # 说明：model.train() 内部已自动跑完 validate 并打印 mAP50，
    # 原来这里额外调用的 model.val() 是重复验证，会再次触发绘图报错，已移除。

    model.export(
        format="onnx", imgsz=IMGSZ, opset=17,
        simplify=True, dynamic=False, half=False,
    )

    # 从模型实际保存目录取导出文件，不写死 runs/baby
    save_dir = Path(getattr(model, "trainer", None).save_dir) if getattr(model, "trainer", None) else RUNS / "baby"
    best = save_dir / "weights" / "best.onnx"
    if not best.exists():
        alt = save_dir / "weights" / "last.onnx"
        if alt.exists():
            best = alt
        else:
            raise SystemExit(f"导出失败，没找到 {best}（也没有 {alt}）")
    target = BASE / "baby.onnx"
    shutil.copy2(best, target)

    print(f"\n=== 验证 {target} ===")
    verify(target)
    print(f"\n完成：{target}")
    print("把 baby.onnx 拷到部署包 bin/ 目录，配置 enabled: true、imgsz: 640")


if __name__ == "__main__":
    main()
