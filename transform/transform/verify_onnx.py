"""
导出 best.onnx 后验证：确认模型能被 ONNX Runtime 正确加载、输入输出维度符合预期。

在 Colab 中：训练并导出后运行本文件（需 pip install onnxruntime，Colab notebook 里已装）。
也可在本地装了 onnxruntime 的环境跑，把 MODEL 改成实际路径。

服务端 BabyDetector 会按同样的输入做推理，这里的 shape 对得上，部署时才不会踩坑。
"""

from pathlib import Path

MODEL = Path("/content/runs/baby/weights/best.onnx")


def main():
    import numpy as np
    import onnxruntime as ort

    if not MODEL.exists():
        raise SystemExit(f"找不到模型: {MODEL}，请先执行导出单元格")

    sess = ort.InferenceSession(str(MODEL), providers=["CPUExecutionProvider"])
    inputs = sess.get_inputs()
    outputs = sess.get_outputs()
    print("输入:")
    for i in inputs:
        print(f"  {i.name} shape={i.shape} type={i.type}")
    print("输出:")
    for o in outputs:
        print(f"  {o.name} shape={o.shape} type={o.type}")

    # 用一张空白图推理一次，确认链路通
    inp = inputs[0]
    shape = [int(x) if isinstance(x, int) else 1 for x in inp.shape]
    dummy = np.zeros(shape, dtype=np.float32)
    result = sess.run([o.name for o in outputs], {inp.name: dummy})
    print(f"试推理输出 shape: {result[0].shape}")

    # YOLO 导出通常是 [1, 3, 640, 640] 输入；不是这个尺寸时提醒检查 imgsz 配置
    if shape[2:] not in ([640, 640], [192, 320]) and len(shape) == 4:
        print(f"提示：输入尺寸为 {shape[2:]}，请确保后端 xiaoyan.monitor.baby.imgsz 与训练导出时一致")
    print("验证通过：模型可被服务端 ONNX Runtime 加载")


if __name__ == "__main__":
    main()
