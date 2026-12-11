"""
自动检测 CUDA 并安装本地训练环境（Windows / Linux 通用）。

用法: python setup.py

它会：
  1. 检测 Python 版本与 NVIDIA 显卡 / CUDA 版本
  2. 有独显装 GPU 版 PyTorch（cu130 / cu126 / cu118），没有则装 CPU 版；
     若当前环境是 CPU 版 torch，会自动卸载后重装 GPU 版
  3. 安装 ultralytics / onnx / onnxruntime 等依赖
  4. 打印 torch 检测结果（GPU 型号或 CPU）

有独显 → GPU 训练，快；没有独显 → 自动用 CPU，能跑但很慢。
train.py 会按 torch.cuda.is_available() 自动选 device，无需手动改。
"""

import re
import subprocess
import sys


def run(cmd):
    print('>', ' '.join(str(x) for x in cmd), flush=True)
    subprocess.check_call([str(x) for x in cmd])


def nvidia_smi_output():
    try:
        return subprocess.check_output(
            ["nvidia-smi"], text=True, stderr=subprocess.STDOUT
        )
    except (FileNotFoundError, subprocess.CalledProcessError):
        return None


def cuda_version(out):
    """兼容两种 nvidia-smi 输出：旧 "CUDA Version: 12.4"、新 "CUDA UMD Version: 13.3"。
    返回 (主版本, 次版本)，解析不到返回 None。"""
    m = re.search(r"CUDA\s+(?:UMD\s+)?Version:\s*(\d+)\.(\d+)", out or "")
    return (int(m.group(1)), int(m.group(2))) if m else None


def torch_state():
    """探测当前 Python 环境里的 torch：(是否安装, CUDA 是否可用, 版本号)。"""
    code = (
        "import torch; print(torch.__version__); "
        "print(1 if torch.cuda.is_available() else 0)"
    )
    try:
        out = subprocess.check_output(
            [sys.executable, "-c", code], text=True, stderr=subprocess.STDOUT
        )
        lines = [x.strip() for x in out.strip().splitlines() if x.strip()]
        version = lines[0] if lines else "?"
        cuda_ok = bool(lines) and lines[-1] == "1"
        return True, cuda_ok, version
    except Exception:
        return False, False, None


def main():
    print("=== Python ===")
    print(sys.version)
    if sys.version_info < (3, 9):
        raise SystemExit("Python 版本过低，请装 3.10 或 3.11")
    if sys.version_info >= (3, 13):
        print("提示：Python 3.13 较新，个别 wheel 可能缺失；若安装失败请换 3.10 / 3.11")

    print("\n=== 显卡 / CUDA 检测 ===")
    out = nvidia_smi_output()
    ver = cuda_version(out)
    if out is not None:
        for line in out.splitlines():
            if "GPU" in line or "CUDA Version" in line:
                print(line.rstrip())

    # 没有 nvidia-smi 输出 = 没有 NVIDIA 驱动 = 真没独显，才走 CPU 版
    if out is None:
        print("未检测到 NVIDIA 驱动（nvidia-smi 不可用）→ 安装 CPU 版 PyTorch")

    index = None
    tag = None
    if out is not None:
        # 驱动能跑就认定有独显；CUDA 版本只用来选安装源。
        # 新驱动(13.x)必须配 cu130 —— 旧脚本一律 cu121 会被 torch 2.14 的源拒绝。
        if ver and ver[0] >= 13:
            index, tag = "https://download.pytorch.org/whl/cu130", "cu130"
        elif ver and ver[0] == 12:
            index, tag = "https://download.pytorch.org/whl/cu126", "cu126"
        elif ver and ver[0] == 11 and ver[1] >= 8:
            index, tag = "https://download.pytorch.org/whl/cu118", "cu118"
        elif ver is None:
            index, tag = "https://download.pytorch.org/whl/cu126", "cu126"
            print("警告：有独显但未能解析 CUDA 版本，按 cu126 尝试；",
                  "若 torch 装不上请手动指定源")
        else:
            print("CUDA 版本过旧（低于 11.8）→ 装 CPU 版；建议升级显卡驱动")

    if index:
        vstr = f"{ver[0]}.{ver[1]}" if ver else "未知"
        print(f"检测到独显，CUDA {vstr} → 安装 GPU 版 PyTorch（{tag}）")

        installed, cuda_ok, cur_ver = torch_state()
        if installed:
            print(f"当前 torch={cur_ver}，CUDA 可用={'是' if cuda_ok else '否'}")
        else:
            print("当前未安装 torch")

        if not cuda_ok:
            if installed:
                # CPU/GPU wheel 版本号常常相同，pip 会认为依赖已满足而跳过替换，
                # 必须先卸载，否则装完 torch.cuda.is_available() 仍是 False。
                print("→ 现有 torch 不是 GPU 版，先卸载再安装（pip 不会自动替换同版本号）")
                run([sys.executable, "-m", "pip", "uninstall", "-y",
                     "torch", "torchvision", "torchaudio"])
            print(f"\n=== 安装 PyTorch（{tag}，包较大，请耐心等待）===")
            run([sys.executable, "-m", "pip", "install", "torch", "torchvision",
                 "--index-url", index])
        else:
            print("→ 当前已是可用 CUDA 版 PyTorch，跳过安装")
    else:
        print("\n=== 安装 PyTorch（CPU 版）===")
        run([sys.executable, "-m", "pip", "install", "torch", "torchvision",
             "--index-url", "https://download.pytorch.org/whl/cpu"])

    print("\n=== 安装训练依赖 ===")
    run([sys.executable, "-m", "pip", "install",
         "ultralytics", "onnx", "onnxruntime", "numpy", "pillow"])

    print("\n=== 安装结果 ===")
    subprocess.check_call([
        sys.executable, "-c",
        "import torch; print('torch:', torch.__version__); "
        "print('CUDA 可用:', torch.cuda.is_available()); "
        "print('设备:', torch.cuda.get_device_name(0) if torch.cuda.is_available() else 'CPU')"
    ])
    if index:
        installed, cuda_ok, cur_ver = torch_state()
        if not cuda_ok:
            print("\n警告：GPU 版 torch 已安装，但 torch.cuda.is_available() 仍为 False。常见原因：")
            print("  1) 驱动版本偏低，低于该 CUDA 源的最低要求（cu130 需较新驱动）")
            print("  2) 旧版 torch 文件残留 —— 手动删除 site-packages 下的 torch*/torchvision* 后重装")
            print("  3) 多个 Python 环境混用 —— 确认 setup.py 与 train.py 用的是同一个 python")
            raise SystemExit("GPU 未就绪，请按上面提示处理后重跑 setup.py")
        print("\n环境就绪（GPU）。接下来：python prepare_data.py")
    else:
        print("\n环境就绪（CPU）。CPU 训练很慢，建议先调小 train.py 顶部的 "
              "EPOCHS / BATCH 跑通流程。接下来：python prepare_data.py")


if __name__ == "__main__":
    main()
