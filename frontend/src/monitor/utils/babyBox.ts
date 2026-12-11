/** 婴儿检测框坐标换算：把归一化框映射到 object-fit:contain 的实际显示区域。 */

export interface Rect { left: number; top: number; width: number; height: number }
export interface BabyBox { x: number; y: number; w: number; h: number }

/**
 * stage 固定 STAGE_ASPECT；图片按 contain 缩放后，在 stage 内的实际显示矩形（百分比）。
 * 图更宽则宽度铺满、上下留白；图更高则高度铺满、左右留白。
 */
export function containRect(imgW: number, imgH: number, stageAspect: number): Rect {
  if (!imgW || !imgH) return { left: 0, top: 0, width: 100, height: 100 };
  const imgAspect = imgW / imgH;
  if (imgAspect >= stageAspect) {
    const height = (stageAspect / imgAspect) * 100;
    return { left: 0, top: (100 - height) / 2, width: 100, height };
  }
  const width = (imgAspect / stageAspect) * 100;
  return { left: (100 - width) / 2, top: 0, width, height: 100 };
}

/** 把归一化检测框换算成相对 stage 的百分比样式，保证任意画面比例都贴合图片。 */
export function boxPercent(box: BabyBox, rect: Rect): Rect {
  return {
    left: rect.left + box.x * rect.width,
    top: rect.top + box.y * rect.height,
    width: box.w * rect.width,
    height: box.h * rect.height,
  };
}
