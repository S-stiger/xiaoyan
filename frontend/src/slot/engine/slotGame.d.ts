/** 老虎机引擎工厂类型声明（实现为 slotGame.js）。 */
export interface SlotGameContext {
  root: HTMLElement;
  $: (id: string) => HTMLElement;
  api: unknown;
  goBack: () => void;
  openAdmin?: () => void;
  openPoints?: () => void;
  openLeaderboard?: () => void;
  openAgent?: () => void;
  isAdmin?: () => boolean;
}
export interface SlotGameController {
  start: () => Promise<void>;
  destroy: () => void;
}
export function createSlotGame(ctx: SlotGameContext): SlotGameController;
