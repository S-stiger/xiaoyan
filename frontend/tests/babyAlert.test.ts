import { describe, expect, it } from 'vitest';
import { ANNOUNCE_COOLDOWN_MS, shouldAnnounce, isWakeTransition } from '../src/monitor/audio/babyAlert';

describe('宝宝醒了语音播报门控', () => {
  it('只有 MOVING 状态才播报', () => {
    expect(shouldAnnounce('MOVING', true, 100000, 0)).toBe(true);
    expect(shouldAnnounce('QUIET', true, 100000, 0)).toBe(false);
    expect(shouldAnnounce('NO_BABY', true, 100000, 0)).toBe(false);
    expect(shouldAnnounce('OFF', true, 100000, 0)).toBe(false);
  });

  it('检测关闭时不播报', () => {
    expect(shouldAnnounce('MOVING', false, 100000, 0)).toBe(false);
  });

  it('冷却期内不重复播报', () => {
    expect(shouldAnnounce('MOVING', true, 90000 + 1, 90000)).toBe(false);
    expect(shouldAnnounce('MOVING', true, 90000 + ANNOUNCE_COOLDOWN_MS - 1, 90000)).toBe(false);
  });

  it('重置后（lastMs=0）首次可播报', () => {
    expect(shouldAnnounce('MOVING', true, 100000, 0)).toBe(true);
  });

  it('冷却期结束可再次播报', () => {
    expect(shouldAnnounce('MOVING', true, 90000 + ANNOUNCE_COOLDOWN_MS, 90000)).toBe(true);
    expect(shouldAnnounce('MOVING', true, 90000 + ANNOUNCE_COOLDOWN_MS + 1, 90000)).toBe(true);
  });

  it('支持自定义冷却时长', () => {
    expect(shouldAnnounce('MOVING', true, 5000, 0, 3000)).toBe(true);
    expect(shouldAnnounce('MOVING', true, 2999, 0, 3000)).toBe(false);
  });

  it('时间倒流不播报', () => {
    expect(shouldAnnounce('MOVING', true, 1000, 5000)).toBe(false);
  });
});

describe('醒来状态转换判定', () => {
  it('安静/没宝宝转有动作才算醒来', () => {
    expect(isWakeTransition('QUIET', 'MOVING')).toBe(true);
    expect(isWakeTransition('NO_BABY', 'MOVING')).toBe(true);
  });

  it('刚接入收到补发的 MOVING 不算醒来', () => {
    expect(isWakeTransition(null, 'MOVING')).toBe(false);
  });

  it('持续 MOVING 不重复算醒来', () => {
    expect(isWakeTransition('MOVING', 'MOVING')).toBe(false);
  });

  it('非 MOVING 目标状态不算醒来', () => {
    expect(isWakeTransition('MOVING', 'QUIET')).toBe(false);
    expect(isWakeTransition('QUIET', 'NO_BABY')).toBe(false);
    expect(isWakeTransition(null, 'QUIET')).toBe(false);
  });
});
