<script setup lang="ts">
import { RouterView } from 'vue-router'
</script>

<template>
  <div class="app-shell">
    <header class="site-header">
      <a class="brand" href="/" aria-label="RAG Lab 首页">
        <span class="brand-mark" aria-hidden="true">
          <svg viewBox="0 0 24 24" fill="none">
            <path d="M5 7.5h8.5a3.5 3.5 0 0 1 0 7H9" />
            <path d="M9 11v8M5 4v16" />
            <circle cx="18.5" cy="5.5" r="1.5" />
          </svg>
        </span>
        <span class="brand-copy">
          <strong>RAG Lab</strong>
          <small>Retrieval Workbench</small>
        </span>
      </a>

      <div class="runtime-status" aria-label="当前模型配置">
        <span class="runtime-item">
          <span class="status-dot status-dot-live"></span>
          <span>Chat</span>
          <strong>Qwen Plus</strong>
        </span>
        <span class="runtime-divider"></span>
        <span class="runtime-item">
          <span>Embedding</span>
          <strong>v4 · 1024d</strong>
        </span>
      </div>
    </header>

    <main>
      <RouterView />
    </main>
  </div>
</template>
