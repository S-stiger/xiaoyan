<script setup lang="ts">
import { ref } from 'vue';
import { XMAS_THEMES } from '../domain/themes';

interface Props {
  themeId: string;
  enableBlessing: boolean;
  enablePhotos: boolean;
  enableThemes: boolean;
}

const props = defineProps<Props>();
const emit = defineEmits<{
  (e: 'start', payload: { blessing: string; photoUrls: string[] }): void;
  (e: 'theme', id: string): void;
  (e: 'skip'): void;
  (e: 'exit'): void;
}>();

/** 最多挂 8 张，避免树上过密、object URL 过多。 */
const MAX_PHOTOS = 8;
const blessing = ref('');
const photoUrls = ref<string[]>([]);
const photoNames = ref<string[]>([]);

function onPhotoChange(e: Event): void {
  const input = e.target as HTMLInputElement;
  const files = Array.from(input.files ?? []);
  if (!files.length) return;
  // 追加新选的，超出上限的丢弃；每张建独立 object URL，父组件负责释放
  const room = MAX_PHOTOS - photoUrls.value.length;
  for (const file of files.slice(0, Math.max(0, room))) {
    photoUrls.value.push(URL.createObjectURL(file));
    photoNames.value.push(file.name.length > 10 ? `${file.name.slice(0, 10)}…` : file.name);
  }
  // 允许再次选同一批文件
  input.value = '';
}

function removePhoto(index: number): void {
  const [url] = photoUrls.value.splice(index, 1);
  if (url) URL.revokeObjectURL(url);
  photoNames.value.splice(index, 1);
}

function onStart(): void {
  emit('start', { blessing: blessing.value.trim(), photoUrls: [...photoUrls.value] });
}

/** 父组件离开页面时调用，释放全部 object URL。 */
function releasePhoto(): void {
  photoUrls.value.forEach((u) => URL.revokeObjectURL(u));
  photoUrls.value = [];
  photoNames.value = [];
}

defineExpose({ releasePhoto });
</script>

<template>
  <div class="xmas-overlay">
    <div class="xmas-setup-container">
      <div v-if="props.enableBlessing" class="xmas-setup-group">
        <label class="xmas-setup-label">写一句祝福（可跳过）</label>
        <input
          v-model="blessing"
          class="xmas-setup-input"
          type="text"
          maxlength="40"
          placeholder="愿新岁如星，岁岁欢喜"
        />
      </div>

      <div v-if="props.enablePhotos" class="xmas-setup-group">
        <label class="xmas-setup-label">添几张照片（可跳过，最多 {{ MAX_PHOTOS }} 张）</label>
        <label class="xmas-file-wrapper">
          <span class="xmas-file-btn" :class="{ selected: photoUrls.length > 0 }">
            {{ photoUrls.length ? `已选 ${photoUrls.length} 张（点击继续添加）` : '选择照片' }}
          </span>
          <input type="file" accept="image/*" multiple style="position:absolute;left:0;top:0;width:100%;height:100%;opacity:0;cursor:pointer" @change="onPhotoChange" />
        </label>
        <div v-if="photoUrls.length" class="xmas-photo-list">
          <div v-for="(url, i) in photoUrls" :key="url" class="xmas-photo-item">
            <img :src="url" :alt="photoNames[i]" />
            <button type="button" class="xmas-photo-remove" :aria-label="`移除第 ${i + 1} 张`" @click="removePhoto(i)">×</button>
          </div>
        </div>
      </div>

      <div v-if="props.enableThemes" class="xmas-setup-group">
        <label class="xmas-setup-label">选择配色</label>
        <div class="xmas-theme-row">
          <button
            v-for="t in XMAS_THEMES"
            :key="t.id"
            type="button"
            class="xmas-theme-chip"
            :class="{ active: t.id === props.themeId }"
            @click="emit('theme', t.id)"
          >{{ t.name }}</button>
        </div>
      </div>

      <button type="button" class="xmas-action-btn" @click="onStart">点 亮 星 光</button>
      <div><button type="button" class="xmas-ghost-btn" @click="emit('skip')">直接看看</button></div>
      <div><button type="button" class="xmas-exit-btn" @click="emit('exit')">返回菜单</button></div>
    </div>
  </div>
</template>
