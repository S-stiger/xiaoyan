<script setup lang="ts">
import { ref, watch } from 'vue';
import NavBar from '../../shared/components/NavBar.vue';
import { app, go, startCasting } from '../../app/stores/app';
import { validateQuestion } from '../utils/question';

const question = ref('');
const error = ref('');

watch(() => app.screen, (screen) => {
  if (screen === 'ask') {
    question.value = '';
    error.value = '';
  }
}, { immediate: true });

function next(): void {
  const q = question.value.trim();
  const msg = validateQuestion(q);
  if (msg) { error.value = msg; return; }
  error.value = '';
  startCasting(q);
}
</script>

<template>
  <section class="screen" v-show="app.screen === 'ask'">
    <NavBar title="提问" :back="true" @back="go('home')" />
    <p class="hint">一次只问一件事。问题越具体，参考越贴合。<br />例如：这个月是否适合主动争取某个机会？<br />卦象提供文化视角，不预测具体结果，也不替代医学或投资判断。</p>
    <textarea v-model="question" maxlength="60" placeholder="把你的困惑写成一个具体问题……" @input="error = ''"></textarea>
    <div class="counter">{{ question.length }}/60</div>
    <div class="accent" style="font-size:13px;min-height:22px;margin-top:10px">{{ error }}</div>
    <button class="btn primary" type="button" @click="next">下一步 · 去起卦</button>
  </section>
</template>
