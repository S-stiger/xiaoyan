import { describe, expect, it } from 'vitest';
import { boxPercent, containRect } from '../src/monitor/utils/babyBox';

describe('婴儿检测框坐标换算', () => {
  const STAGE = 4 / 3;

  it('无图片尺寸时框铺满 stage', () => {
    expect(containRect(0, 0, STAGE)).toEqual({ left: 0, top: 0, width: 100, height: 100 });
  });

  it('4:3 图片铺满，无留白', () => {
    const r = containRect(640, 480, STAGE);
    expect(r.left).toBe(0);
    expect(r.top).toBe(0);
    expect(r.width).toBeCloseTo(100);
    expect(r.height).toBeCloseTo(100);
  });

  it('16:9 宽屏图：宽度铺满，上下留白居中', () => {
    const r = containRect(640, 360, STAGE);
    expect(r.width).toBe(100);
    expect(r.height).toBeLessThan(100);
    expect(r.top).toBeCloseTo((100 - r.height) / 2);
  });

  it('竖屏 3:4 图：高度铺满，左右留白居中', () => {
    const r = containRect(360, 480, STAGE);
    expect(r.height).toBe(100);
    expect(r.width).toBeLessThan(100);
    expect(r.left).toBeCloseTo((100 - r.width) / 2);
  });

  it('4:3 图上归一化框原样映射成百分比', () => {
    const rect = containRect(640, 480, STAGE);
    const pct = boxPercent({ x: 0.25, y: 0.5, w: 0.5, h: 0.25 }, rect);
    expect(pct.left).toBeCloseTo(25);
    expect(pct.top).toBeCloseTo(50);
    expect(pct.width).toBeCloseTo(50);
    expect(pct.height).toBeCloseTo(25);
  });

  it('宽屏图下框按显示区域缩放并加留白偏移', () => {
    const rect = containRect(640, 360, STAGE); // 高度约 75%
    const pct = boxPercent({ x: 0, y: 0, w: 1, h: 1 }, rect);
    expect(pct.left).toBeCloseTo(0);
    expect(pct.top).toBeCloseTo(rect.top);
    expect(pct.width).toBeCloseTo(100);
    expect(pct.height).toBeCloseTo(rect.height);
  });
});
