<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue'
import {
  ragApi,
  type ChunkingExperimentResponse,
  type ChunkingStrategy,
  type ChunkPreviewResponse,
  type DocumentChunk,
  type DocumentSummary,
  type ExpectedChunk,
  type GenerationDiagnostics,
  type RetrievalEvaluationCase,
  type RetrievalEvaluationResponse,
  type RetrievalOptions,
  type RetrievalResponse,
  type RetrievedChunk,
} from '@/api'

type EditableEvaluationCase = RetrievalEvaluationCase & {
  expectedChunks: [ExpectedChunk]
}

const testMessage = ref('请用一句话解释什么是 RAG。')
const testAnswer = ref('')
const source = ref('rag-notes.md')
const content =
  ref(`RAG（Retrieval-Augmented Generation，检索增强生成）先从外部知识库中检索与问题相关的资料，再将资料作为上下文交给大语言模型生成答案。

一个基础 RAG 流程通常包含文档加载、文本分块、向量化、向量检索、Prompt 拼接和答案生成六个步骤。

分块过大可能引入无关信息，分块过小则可能破坏语义完整性。TopK 和相似度阈值共同决定进入 Prompt 的上下文。`)
const query = ref('它包括哪些步骤？')
const rewriteContext = ref('当前讨论对象是基础 RAG 流程。')
const chunkingStrategy = ref<ChunkingStrategy>('SENTENCE')
const chunkSeparator = ref('\\n\\n')
const chunkSize = ref(500)
const chunkOverlap = ref(100)
const preview = ref<ChunkPreviewResponse | null>(null)
const chunkingExperiment = ref<ChunkingExperimentResponse | null>(null)
const storedChunks = ref<DocumentChunk[]>([])
const storedDocumentId = ref('')
const documents = ref<DocumentSummary[]>([])
const selectedFile = ref<File | null>(null)
const replaceExisting = ref(false)
const candidateTopK = ref(10)
const finalTopK = ref(3)
const threshold = ref(0.5)
const enableQueryRewrite = ref(true)
const enableHybridSearch = ref(true)
const enableRerank = ref(true)
const filterSource = ref('')
const filterDocumentId = ref('')
const chunks = ref<RetrievedChunk[]>([])
const retrievalResult = ref<RetrievalResponse | null>(null)
const answer = ref('')
const references = ref<RetrievedChunk[]>([])
const promptPreview = ref('')
const generationDiagnostics = ref<GenerationDiagnostics | null>(null)
const evaluation = ref<RetrievalEvaluationResponse | null>(null)
const evaluationCases = ref<EditableEvaluationCase[]>([
  {
    name: '基础流程召回',
    query: '基础 RAG 流程包括哪些步骤？',
    expectedChunks: [{ source: 'rag-notes.md', chunkIndex: 0 }],
  },
  {
    name: '分块参数召回',
    query: '分块过大或过小会带来什么问题？',
    expectedChunks: [{ source: 'rag-notes.md', chunkIndex: 0 }],
  },
  {
    name: '召回参数召回',
    query: 'TopK 和相似度阈值会影响什么？',
    expectedChunks: [{ source: 'rag-notes.md', chunkIndex: 0 }],
  },
])
const notice = ref('')
const error = ref('')
const activeAction = ref('')

const isBusy = computed(() => activeAction.value !== '')
const retrievalFilters = computed(() => ({
  source: filterSource.value,
  documentId: filterDocumentId.value,
}))
const retrievalOptions = computed<RetrievalOptions>(() => ({
  rewriteQuery: enableQueryRewrite.value,
  rewriteContext: rewriteContext.value,
  hybridSearch: enableHybridSearch.value,
  rerank: enableRerank.value,
  candidateTopK: candidateTopK.value,
  finalTopK: finalTopK.value,
}))
const activeFilterCount = computed(
  () => [filterSource.value, filterDocumentId.value].filter((value) => value.trim()).length,
)
const completedStages = computed(() => [
  Boolean(testAnswer.value),
  Boolean(storedDocumentId.value || documents.value.length > 0),
  chunks.value.length > 0,
  Boolean(answer.value),
])
const activeStage = computed(() => {
  if (answer.value) return 3
  if (chunks.value.length) return 3
  if (storedDocumentId.value) return 2
  if (testAnswer.value) return 1
  return 0
})
const chunkUnitLabel = computed(() =>
  chunkingStrategy.value === 'TOKEN_ESTIMATE' ? '估算 token' : '字符',
)
const isFixedStringStrategy = computed(() => chunkingStrategy.value === 'FIXED_STRING')
const chunkingStrategyOptions: { value: ChunkingStrategy; label: string }[] = [
  { value: 'SENTENCE', label: '句子边界' },
  { value: 'FIXED_CHAR', label: '固定长度字符' },
  { value: 'FIXED_STRING', label: '按字符串分隔' },
  { value: 'MARKDOWN', label: 'Markdown 标题' },
  { value: 'TOKEN_ESTIMATE', label: 'Token 估算' },
]

onMounted(() => {
  loadDocuments().catch(() => {
    documents.value = []
  })
})

watch(chunkSize, (value) => {
  if (chunkOverlap.value >= value) {
    chunkOverlap.value = Math.max(0, value - 1)
  }
})

watch(candidateTopK, (value) => {
  if (finalTopK.value > value) {
    finalTopK.value = value
  }
})

async function run(action: string, task: () => Promise<void>) {
  activeAction.value = action
  error.value = ''
  notice.value = ''
  try {
    await task()
  } catch (caught) {
    error.value = caught instanceof Error ? caught.message : '请求失败'
  } finally {
    activeAction.value = ''
  }
}

function testModel() {
  return run('test', async () => {
    const result = await ragApi.testChat(testMessage.value)
    testAnswer.value = result.answer
    notice.value = 'Qwen 对话链路正常。'
  })
}

function ingest() {
  return run('ingest', async () => {
    const result = await ragApi.ingestText(
      source.value,
      content.value,
      chunkingStrategy.value,
      chunkSeparator.value,
      chunkSize.value,
      chunkOverlap.value,
      replaceExisting.value,
    )
    storedChunks.value = result.chunks
    storedDocumentId.value = result.documentId
    preview.value = {
      chunkingStrategy: result.chunkingStrategy,
      chunkUnit: result.chunkUnit,
      chunkSeparator: result.chunkSeparator,
      chunkSize: result.chunkSize,
      chunkOverlap: result.chunkOverlap,
      originalCharacterCount: content.value.trim().length,
      estimatedTokenCount: result.chunks.reduce((sum, chunk) => sum + chunk.estimatedTokenCount, 0),
      chunks: result.chunks,
    }
    await loadDocuments()
    if (result.duplicate) {
      notice.value = `内容重复，已复用现有文档：${result.documentId}。`
    } else if (result.replacedDocumentIds.length) {
      notice.value = `覆盖完成：移除 ${result.replacedDocumentIds.length} 个旧版本，写入 ${result.chunkCount} 个分块。`
    } else {
      notice.value = `入库完成：生成 ${result.chunkCount} 个分块。`
    }
  })
}

function ingestFile() {
  return run('upload', async () => {
    if (!selectedFile.value) {
      throw new Error('请选择 .md、.txt 或 PDF 文件')
    }
    const result = await ragApi.ingestFile(
      selectedFile.value,
      source.value,
      chunkingStrategy.value,
      chunkSeparator.value,
      chunkSize.value,
      chunkOverlap.value,
      replaceExisting.value,
    )
    storedChunks.value = result.chunks
    storedDocumentId.value = result.documentId
    preview.value = {
      chunkingStrategy: result.chunkingStrategy,
      chunkUnit: result.chunkUnit,
      chunkSeparator: result.chunkSeparator,
      chunkSize: result.chunkSize,
      chunkOverlap: result.chunkOverlap,
      originalCharacterCount: result.chunks.reduce((sum, chunk) => sum + chunk.characterCount, 0),
      estimatedTokenCount: result.chunks.reduce((sum, chunk) => sum + chunk.estimatedTokenCount, 0),
      chunks: result.chunks,
    }
    await loadDocuments()
    if (result.duplicate) {
      notice.value = `文件内容重复，已复用现有文档：${result.documentId}。`
    } else if (result.replacedDocumentIds.length) {
      notice.value = `文件覆盖入库完成：移除 ${result.replacedDocumentIds.length} 个旧版本，写入 ${result.chunkCount} 个分块。`
    } else {
      notice.value = `文件入库完成：写入 ${result.chunkCount} 个分块。`
    }
  })
}

function handleFileSelection(event: Event) {
  const input = event.target as HTMLInputElement
  selectedFile.value = input.files?.[0] ?? null
  if (selectedFile.value && !source.value.trim()) {
    source.value = selectedFile.value.name
  }
}

function previewChunks() {
  return run('preview', async () => {
    preview.value = await ragApi.previewChunks(
      source.value,
      content.value,
      chunkingStrategy.value,
      chunkSeparator.value,
      chunkSize.value,
      chunkOverlap.value,
    )
    storedChunks.value = []
    storedDocumentId.value = ''
    notice.value = `预览完成：${preview.value.originalCharacterCount} 个字符被切成 ${preview.value.chunks.length} 块。`
  })
}

function compareChunking() {
  return run('experiment', async () => {
    chunkingExperiment.value = await ragApi.compareChunking(
      source.value,
      content.value,
      query.value,
      finalTopK.value,
      threshold.value,
      true,
    )
    notice.value = `策略实验完成：已比较 ${chunkingExperiment.value.variants.length} 种分块方案。`
  })
}

function clearKnowledgeBase() {
  const confirmed = window.confirm('确定清空知识库吗？所有已入库的向量分块都会被删除。')
  if (!confirmed) return

  return run('clear', async () => {
    const result = await ragApi.clearKnowledgeBase()
    preview.value = null
    chunkingExperiment.value = null
    storedChunks.value = []
    storedDocumentId.value = ''
    chunks.value = []
    documents.value = []
    retrievalResult.value = null
    answer.value = ''
    references.value = []
    promptPreview.value = ''
    generationDiagnostics.value = null
    evaluation.value = null
    notice.value = result.message
  })
}

function refreshDocuments() {
  return run('documents', loadDocuments)
}

async function loadDocuments() {
  documents.value = await ragApi.listDocuments()
}

function applyDocumentFilter(document: DocumentSummary) {
  filterSource.value = document.source
  filterDocumentId.value = document.documentId
  notice.value = `已将检索范围限定到：${document.source}`
}

function deleteDocument(document: DocumentSummary) {
  const confirmed = window.confirm(`确定删除 ${document.source} 吗？将移除 ${document.chunkCount} 个向量分块。`)
  if (!confirmed) return

  return run(`delete-${document.documentId}`, async () => {
    const result = await ragApi.deleteDocument(document.documentId)
    documents.value = documents.value.filter((item) => item.documentId !== document.documentId)
    if (storedDocumentId.value === document.documentId) {
      storedDocumentId.value = ''
      storedChunks.value = []
    }
    if (filterDocumentId.value === document.documentId) {
      filterDocumentId.value = ''
    }
    chunks.value = chunks.value.filter((chunk) => chunk.documentId !== document.documentId)
    references.value = references.value.filter((chunk) => chunk.documentId !== document.documentId)
    notice.value = result.message
  })
}

function search() {
  return run('search', async () => {
    const result = await ragApi.search(
      query.value,
      threshold.value,
      retrievalFilters.value,
      retrievalOptions.value,
    )
    retrievalResult.value = result
    chunks.value = result.results
    answer.value = ''
    references.value = []
    promptPreview.value = ''
    generationDiagnostics.value = null
    notice.value = `检索完成：候选 ${result.candidates.length} 个，最终 ${result.results.length} 个。`
  })
}

function ask() {
  return run('ask', async () => {
    answer.value = ''
    references.value = []
    promptPreview.value = ''
    generationDiagnostics.value = null
    await ragApi.ragChatStream(
      query.value,
      threshold.value,
      retrievalFilters.value,
      retrievalOptions.value,
      {
        onMeta(result) {
          references.value = result.references
          promptPreview.value = result.promptPreview
          retrievalResult.value = result.retrieval
          chunks.value = result.retrieval?.results ?? result.references
          generationDiagnostics.value = result.diagnostics
        },
        onToken(text) {
          answer.value += text
        },
        onDone(result) {
          answer.value = result.answer
          references.value = result.references
          promptPreview.value = result.promptPreview
          retrievalResult.value = result.retrieval
          chunks.value = result.retrieval?.results ?? result.references
          generationDiagnostics.value = result.diagnostics
        },
      },
    )
    notice.value = `RAG 完成：使用 ${references.value.length} 个参考分块。`
  })
}

function evaluateRetrieval() {
  return run('evaluate', async () => {
    evaluation.value = await ragApi.evaluateRetrieval(
      evaluationCases.value,
      threshold.value,
      retrievalFilters.value,
      retrievalOptions.value,
    )
    notice.value = `评测完成：${evaluation.value.passedCases} / ${evaluation.value.totalCases} 个用例通过。`
  })
}

function formatScore(score: number | null) {
  return score == null ? '—' : score.toFixed(4)
}

function formatPercent(value: number) {
  return `${Math.round(value * 100)}%`
}

function formatAverage(value: number) {
  return value.toFixed(1)
}

function formatDate(value: string) {
  if (!value) return '旧数据'
  return new Intl.DateTimeFormat('zh-CN', {
    month: '2-digit',
    day: '2-digit',
    hour: '2-digit',
    minute: '2-digit',
  }).format(new Date(value))
}

function diagnosticsLabel(status: string) {
  const labels: Record<string, string> = {
    ANSWERED: '已回答',
    KNOWLEDGE_BASE_EMPTY: '知识库为空',
    SIMILARITY_THRESHOLD_TOO_HIGH: '阈值过高',
    TOPK_TOO_SMALL: 'TopK 太小',
    RETRIEVED_CONTENT_INSUFFICIENT: '内容不足',
    RETRIEVAL_NO_MATCH: '没有命中',
  }
  return labels[status] ?? status
}

function diagnosticsTone(diagnostics: GenerationDiagnostics | null) {
  if (!diagnostics) return 'neutral'
  if (!diagnostics.citationsValid || diagnostics.answerStatus !== 'ANSWERED') return 'warning'
  return 'success'
}

function shortHash(value: string) {
  return value ? value.slice(0, 10) : 'no-hash'
}

function dismissToast() {
  notice.value = ''
  error.value = ''
}
</script>

<template>
  <section class="workspace-intro">
    <div class="workspace-title-wrap">
      <span class="workspace-context">RAG PIPELINE LAB</span>
      <h1>观察检索增强生成的完整链路</h1>
      <p>独立运行每个阶段，比较分块、召回参数和上下文如何改变最终答案。</p>
    </div>
    <div class="intro-metric" aria-label="当前流程进度">
      <span>Pipeline progress</span>
      <strong>{{ completedStages.filter(Boolean).length }} / 4</strong>
    </div>
  </section>

  <nav class="pipeline-nav" aria-label="RAG 流程导航">
    <a
      v-for="(item, index) in ['模型连接', '文档入库', '向量检索', '答案生成']"
      :key="item"
        class="pipeline-step"
        :class="{ 'is-complete': completedStages[index], 'is-active': activeStage === index }"
        :href="`#stage-${index + 1}`"
      >
      <span class="pipeline-index">0{{ index + 1 }}</span>
      <span class="pipeline-step-copy">
        <strong>{{ item }}</strong>
        <small>{{ ['Chat API', 'Chunk + Embed', 'Hybrid + Rerank', 'Grounded Output'][index] }}</small>
      </span>
      <span class="pipeline-state" aria-hidden="true"></span>
    </a>
  </nav>

  <div
    v-if="notice || error"
    class="toast"
    :class="{ 'toast-error': error }"
    role="status"
    aria-live="polite"
  >
    <span>{{ error || notice }}</span>
    <button type="button" aria-label="关闭提示" @click="dismissToast">
      ×
    </button>
  </div>

  <section class="workspace-grid">
    <article id="stage-1" class="lab-panel connection-panel">
      <header class="panel-header">
        <span class="panel-icon" aria-hidden="true">
          <svg viewBox="0 0 24 24" fill="none">
            <path d="M8 12h8M12 8v8" />
            <circle cx="12" cy="12" r="8" />
          </svg>
        </span>
        <div class="panel-heading">
          <h2>模型连接</h2>
          <p>绕过知识库，验证 Chat API。</p>
        </div>
        <span class="step-chip">01</span>
      </header>
      <div class="panel-body">
        <div class="field">
          <label for="test-message">测试消息</label>
          <textarea id="test-message" v-model="testMessage" rows="4"></textarea>
        </div>
        <button
          class="action-button full-width"
          :disabled="isBusy"
          type="button"
          @click="testModel"
        >
          <span v-if="activeAction === 'test'" class="loading-ring" aria-hidden="true"></span>
          <svg v-else viewBox="0 0 24 24" fill="none" aria-hidden="true">
            <path d="m5 12 4 4L19 6" />
          </svg>
          {{ activeAction === 'test' ? '正在连接' : '测试模型连接' }}
        </button>
        <div v-if="testAnswer" class="output-block">
          <div class="output-block-header"><span>MODEL OUTPUT</span><span>QWEN</span></div>
          <p>{{ testAnswer }}</p>
        </div>
      </div>
    </article>

    <article id="stage-2" class="lab-panel ingestion-panel">
      <header class="panel-header">
        <span class="panel-icon" aria-hidden="true">
          <svg viewBox="0 0 24 24" fill="none">
            <path d="M5 4h10l4 4v12H5z" />
            <path d="M15 4v5h5M8 13h8M8 16h6" />
          </svg>
        </span>
        <div class="panel-heading">
          <h2>文档入库</h2>
          <p>先预览分块，再生成向量并持久化。</p>
        </div>
        <span class="step-chip">02</span>
      </header>
      <div class="panel-body">
        <div class="ingestion-toolbar">
          <div class="field">
            <label for="source">来源名称</label>
            <input id="source" v-model="source" type="text" />
          </div>
          <div class="field">
            <label for="chunking-strategy">分块策略</label>
            <select id="chunking-strategy" v-model="chunkingStrategy">
              <option
                v-for="option in chunkingStrategyOptions"
                :key="option.value"
                :value="option.value"
              >
                {{ option.label }}
              </option>
            </select>
          </div>
          <div class="field">
            <label for="chunk-size">分块大小</label>
            <div class="unit-input">
              <input
                id="chunk-size"
                v-model.number="chunkSize"
                type="number"
                min="100"
                max="4000"
              />
              <span>{{ chunkUnitLabel }}</span>
            </div>
          </div>
          <div class="field">
            <label for="chunk-overlap">重叠量</label>
            <div class="unit-input">
              <input
                id="chunk-overlap"
                v-model.number="chunkOverlap"
                type="number"
                min="0"
                :max="Math.min(1000, chunkSize - 1)"
              />
              <span>{{ chunkUnitLabel }}</span>
            </div>
          </div>
        </div>

        <div class="field">
          <label for="chunk-separator">分块字符串</label>
          <input
            id="chunk-separator"
            v-model="chunkSeparator"
            type="text"
            :disabled="!isFixedStringStrategy"
            placeholder="\\n\\n 或 ==="
          />
          <p class="field-help">
            选择“按字符串分隔”时启用；支持输入 <code>\n</code> 表示换行，例如
            <code>\n\n</code> 会按空行切分。
          </p>
        </div>

        <div class="upload-strip">
          <div class="field">
            <label for="document-file">文件上传</label>
            <input
              id="document-file"
              type="file"
              accept=".md,.txt,.pdf,text/markdown,text/plain,application/pdf"
              @change="handleFileSelection"
            />
            <p class="field-help">
              支持 .md、.txt 和 PDF。PDF 会先抽取文本，再使用当前分块参数入库。
            </p>
          </div>
          <button
            class="action-button secondary upload-button"
            :disabled="isBusy || !selectedFile"
            type="button"
            @click="ingestFile"
          >
            <span v-if="activeAction === 'upload'" class="loading-ring" aria-hidden="true"></span>
            <svg v-else viewBox="0 0 24 24" fill="none" aria-hidden="true">
              <path d="M12 3v12M7 8l5-5 5 5M5 21h14" />
            </svg>
            {{ activeAction === 'upload' ? '正在上传入库' : '上传并入库' }}
          </button>
        </div>

        <div class="field">
          <label for="content">知识库文本</label>
          <textarea id="content" v-model="content" class="document-input" rows="9"></textarea>
          <p class="field-help">
            当前策略：{{ chunkingStrategyOptions.find((item) => item.value === chunkingStrategy)?.label }}。
            <span v-if="isFixedStringStrategy">分隔符：{{ chunkSeparator || '\\n\\n' }}。</span>
            Token 估算使用本地启发式，不调用模型；策略实验会临时向量化，不写入正式知识库。
          </p>
        </div>

        <label class="inline-check">
          <input v-model="replaceExisting" type="checkbox" />
          <span>
            <strong>重新入库覆盖同名来源</strong>
            <small>开启后会先删除相同来源的旧 documentId；关闭时相同内容 hash 会直接复用已有文档。</small>
          </span>
        </label>

        <div class="button-row">
          <button
            class="action-button secondary"
            :disabled="isBusy"
            type="button"
            @click="previewChunks"
          >
            <span v-if="activeAction === 'preview'" class="loading-ring" aria-hidden="true"></span>
            <svg v-else viewBox="0 0 24 24" fill="none" aria-hidden="true">
              <path d="M3 12s3.5-6 9-6 9 6 9 6-3.5 6-9 6-9-6-9-6Z" />
              <circle cx="12" cy="12" r="2.5" />
            </svg>
            {{ activeAction === 'preview' ? '正在计算' : '预览分块' }}
          </button>
          <button class="action-button" :disabled="isBusy" type="button" @click="ingest">
            <span v-if="activeAction === 'ingest'" class="loading-ring" aria-hidden="true"></span>
            <svg v-else viewBox="0 0 24 24" fill="none" aria-hidden="true">
              <path d="M12 3v12M7 10l5 5 5-5M5 20h14" />
            </svg>
            {{ activeAction === 'ingest' ? '正在向量化' : '写入向量库' }}
          </button>
          <button
            class="action-button secondary"
            :disabled="isBusy"
            type="button"
            @click="compareChunking"
          >
            <span v-if="activeAction === 'experiment'" class="loading-ring" aria-hidden="true"></span>
            <svg v-else viewBox="0 0 24 24" fill="none" aria-hidden="true">
              <path d="M4 6h16M4 12h10M4 18h7M17 12l3 3-3 3" />
            </svg>
            {{ activeAction === 'experiment' ? '正在实验' : '策略实验' }}
          </button>
        </div>

        <button class="text-action danger-action" :disabled="isBusy" type="button" @click="clearKnowledgeBase">
          <svg viewBox="0 0 24 24" fill="none" aria-hidden="true">
            <path d="M4 7h16M9 7V4h6v3M7 7l1 13h8l1-13M10 11v5M14 11v5" />
          </svg>
          {{ activeAction === 'clear' ? '正在清空知识库' : '清空知识库' }}
        </button>

        <section class="document-index">
          <header class="preview-summary">
            <div>
              <h3>已入库文档</h3>
              <p>从向量分块元数据派生，用于定位、过滤和按文档删除。</p>
            </div>
            <button
              class="text-action"
              :disabled="isBusy"
              type="button"
              @click="refreshDocuments"
            >
              <svg viewBox="0 0 24 24" fill="none" aria-hidden="true">
                <path d="M4 4v6h6M20 20v-6h-6M6 17A7 7 0 0 0 18 8M18 7A7 7 0 0 0 6 16" />
              </svg>
              {{ activeAction === 'documents' ? '刷新中' : '刷新列表' }}
            </button>
          </header>
          <div v-if="documents.length" class="document-list">
            <article v-for="document in documents" :key="document.documentId" class="document-row">
              <div class="document-main">
                <strong>{{ document.source }}</strong>
                <span>{{ document.documentId }}</span>
              </div>
              <div class="document-metrics">
                <span>{{ document.chunkCount }} chunks</span>
                <span>{{ document.characterCount }} chars</span>
                <span>{{ document.chunkingStrategy }}</span>
                <span>{{ formatDate(document.ingestedAt) }}</span>
                <span>hash {{ shortHash(document.contentHash) }}</span>
              </div>
              <div class="document-actions">
                <button class="text-action" type="button" :disabled="isBusy" @click="applyDocumentFilter(document)">
                  <svg viewBox="0 0 24 24" fill="none" aria-hidden="true">
                    <path d="M4 5h16l-6 7v5l-4 2v-7Z" />
                  </svg>
                  过滤
                </button>
                <button
                  class="text-action danger-action"
                  type="button"
                  :disabled="isBusy"
                  @click="deleteDocument(document)"
                >
                  <svg viewBox="0 0 24 24" fill="none" aria-hidden="true">
                    <path d="M4 7h16M9 7V4h6v3M7 7l1 13h8l1-13M10 11v5M14 11v5" />
                  </svg>
                  删除
                </button>
              </div>
            </article>
          </div>
          <div v-else class="empty-state compact-empty">
            <div>
              <svg viewBox="0 0 24 24" fill="none" aria-hidden="true">
                <path d="M5 4h10l4 4v12H5zM15 4v5h5M8 13h8M8 16h5" />
              </svg>
              <strong>还没有文档索引</strong>
              <span>文本或文件成功入库后，这里会显示 documentId、chunk 数和内容 hash。</span>
            </div>
          </div>
        </section>

        <section v-if="preview" class="preview-panel">
          <header class="preview-summary">
            <div>
              <h3>分块预览</h3>
              <p>
                {{ preview.chunkingStrategy }} · 原文 {{ preview.originalCharacterCount }} 字符 /
                约 {{ preview.estimatedTokenCount }} tokens · SIZE {{ preview.chunkSize }} ·
                OVERLAP {{ preview.chunkOverlap }}
                <template v-if="preview.chunkSeparator">
                  · SEPARATOR {{ preview.chunkSeparator.replaceAll('\n', '\\n') }}
                </template>
              </p>
            </div>
            <span class="chunk-count"
              ><strong>{{ preview.chunks.length }}</strong> chunks</span
            >
          </header>
          <p v-if="storedDocumentId" class="stored-state">
            已向量化并持久化，文档 ID：{{ storedDocumentId }}
          </p>
          <p v-else class="preview-state">仅预览，尚未调用 Embedding 或写入知识库。</p>
          <div class="preview-list">
            <article v-for="chunk in preview.chunks" :key="chunk.index" class="preview-chunk">
              <div>
                <span>CHUNK {{ String(chunk.index).padStart(2, '0') }}</span>
                <strong>{{ chunk.characterCount }} chars · {{ chunk.estimatedTokenCount }} tok</strong>
                <b v-if="storedChunks.length">STORED</b>
              </div>
              <p>{{ chunk.content }}</p>
            </article>
          </div>
        </section>

        <section v-if="chunkingExperiment" class="experiment-panel">
          <header class="preview-summary">
            <div>
              <h3>分块策略实验</h3>
              <p>
                QUERY {{ chunkingExperiment.query }} · TOP {{ chunkingExperiment.topK }} ·
                THRESHOLD {{ chunkingExperiment.similarityThreshold.toFixed(2) }}
              </p>
            </div>
            <span class="chunk-count"
              ><strong>{{ chunkingExperiment.variants.length }}</strong> variants</span
            >
          </header>
          <div class="experiment-list">
            <article
              v-for="variant in chunkingExperiment.variants"
              :key="variant.name"
              class="experiment-item"
            >
              <div class="experiment-item-header">
                <div>
                  <h4>{{ variant.name }}</h4>
                  <p>{{ variant.description }}</p>
                </div>
                <span>{{ variant.chunkingStrategy }}</span>
              </div>
              <div class="experiment-metrics">
                <span>{{ variant.chunkCount }} chunks</span>
                <span>AVG {{ formatAverage(variant.averageCharacters) }} chars</span>
                <span>AVG {{ formatAverage(variant.averageEstimatedTokens) }} tok</span>
                <span>{{ variant.chunkSize }} / {{ variant.chunkOverlap }} {{ variant.chunkUnit }}</span>
              </div>
              <div class="experiment-columns">
                <div>
                  <strong class="experiment-column-title">RETRIEVAL</strong>
                  <ol v-if="variant.retrievedChunks.length" class="experiment-hit-list">
                    <li v-for="chunk in variant.retrievedChunks" :key="chunk.id">
                      <span>chunk {{ chunk.chunkIndex }} · {{ formatScore(chunk.score) }}</span>
                      <p>{{ chunk.content }}</p>
                    </li>
                  </ol>
                  <p v-else class="experiment-empty">没有命中满足阈值的分块。</p>
                </div>
                <div>
                  <strong class="experiment-column-title">ANSWER</strong>
                  <p class="experiment-answer">{{ variant.answer || '未生成答案。' }}</p>
                </div>
              </div>
            </article>
          </div>
        </section>
      </div>
    </article>

    <article id="stage-3" class="lab-panel retrieval-panel">
      <header class="panel-header">
        <span class="panel-icon" aria-hidden="true">
          <svg viewBox="0 0 24 24" fill="none">
            <circle cx="10.5" cy="10.5" r="6.5" />
            <path d="m15.5 15.5 4 4M8 9h5M8 12h3" />
          </svg>
        </span>
        <div class="panel-heading">
          <h2>向量检索</h2>
          <p>观察改写、融合和重排如何改变召回。</p>
        </div>
        <span class="step-chip">03</span>
      </header>
      <div class="panel-body">
        <div class="field">
          <label for="query">用户问题</label>
          <textarea id="query" v-model="query" rows="3"></textarea>
        </div>
        <div class="retrieval-mode-grid" aria-label="检索模式">
          <label class="toggle-card">
            <input v-model="enableQueryRewrite" type="checkbox" />
            <span>
              <strong>Query Rewrite</strong>
              <small>{{ enableQueryRewrite ? 'ON' : 'OFF' }}</small>
            </span>
          </label>
          <label class="toggle-card">
            <input v-model="enableHybridSearch" type="checkbox" />
            <span>
              <strong>Hybrid Search</strong>
              <small>{{ enableHybridSearch ? 'ON' : 'OFF' }}</small>
            </span>
          </label>
          <label class="toggle-card">
            <input v-model="enableRerank" type="checkbox" />
            <span>
              <strong>Rerank</strong>
              <small>{{ enableRerank ? 'ON' : 'OFF' }}</small>
            </span>
          </label>
        </div>
        <div v-if="enableQueryRewrite" class="field">
          <label for="rewrite-context">改写背景</label>
          <input id="rewrite-context" v-model="rewriteContext" type="text" />
        </div>
        <div class="metadata-filter-grid">
          <div class="field">
            <label for="filter-source">来源过滤</label>
            <input id="filter-source" v-model="filterSource" type="text" placeholder="rag-notes.md" />
          </div>
          <div class="field">
            <label for="filter-document">文档 ID 过滤</label>
            <input id="filter-document" v-model="filterDocumentId" type="text" placeholder="入库后生成" />
          </div>
          <span class="filter-count">{{ activeFilterCount }} filters</span>
        </div>
        <div class="parameter-grid">
          <div class="range-control">
            <label for="candidate-top-k"
              ><span>候选 TopK</span><strong>{{ candidateTopK }}</strong></label
            >
            <input id="candidate-top-k" v-model.number="candidateTopK" type="range" min="1" max="20" />
          </div>
          <div class="range-control">
            <label for="final-top-k"
              ><span>最终 TopN</span><strong>{{ finalTopK }}</strong></label
            >
            <input
              id="final-top-k"
              v-model.number="finalTopK"
              type="range"
              min="1"
              :max="candidateTopK"
            />
          </div>
          <div class="range-control">
            <label for="threshold"
              ><span>相似度阈值</span><strong>{{ threshold.toFixed(2) }}</strong></label
            >
            <input
              id="threshold"
              v-model.number="threshold"
              type="range"
              min="0"
              max="1"
              step="0.05"
            />
          </div>
        </div>
        <button
          class="action-button secondary full-width"
          :disabled="isBusy"
          type="button"
          @click="search"
        >
          <span v-if="activeAction === 'search'" class="loading-ring" aria-hidden="true"></span>
          <svg v-else viewBox="0 0 24 24" fill="none" aria-hidden="true">
            <circle cx="11" cy="11" r="7" />
            <path d="m16 16 4 4" />
          </svg>
          {{ activeAction === 'search' ? '正在检索' : '执行增强检索' }}
        </button>

        <section v-if="retrievalResult" class="retrieval-report">
          <header class="retrieval-report-header">
            <div>
              <h3>查询链路</h3>
              <p>{{ retrievalResult.candidates.length }} candidates · {{ retrievalResult.results.length }} final</p>
            </div>
            <span class="query-state">{{ retrievalResult.queryRewritten ? 'REWRITTEN' : 'ORIGINAL' }}</span>
          </header>
          <div class="query-pair">
            <span>原问题</span>
            <p>{{ retrievalResult.originalQuery }}</p>
            <span>检索查询</span>
            <p>{{ retrievalResult.rewrittenQuery }}</p>
          </div>
          <ol class="trace-list">
            <li v-for="item in retrievalResult.trace" :key="item">{{ item }}</li>
          </ol>
        </section>

        <div class="result-list">
          <div v-if="chunks.length === 0" class="empty-state">
            <div>
              <svg viewBox="0 0 24 24" fill="none" aria-hidden="true">
                <path d="M5 6h14M5 12h10M5 18h7" />
              </svg>
              <strong>等待检索结果</strong>
              <span>文档入库后运行检索，这里会显示最终分块、来源和多路分数。</span>
            </div>
          </div>
          <article v-for="(chunk, index) in chunks" :key="chunk.id" class="result-item">
            <div class="result-meta">
              <span class="result-rank">{{ index + 1 }}</span>
              <span>{{ chunk.source }} · {{ chunk.documentId }} · chunk {{ chunk.chunkIndex }}</span>
              <strong class="score-badge">{{ formatScore(chunk.score) }}</strong>
            </div>
            <div class="score-strip">
              <span>V {{ formatScore(chunk.vectorScore) }}</span>
              <span>K {{ formatScore(chunk.keywordScore) }}</span>
              <span>F {{ formatScore(chunk.fusedScore) }}</span>
              <span>R {{ formatScore(chunk.rerankScore) }}</span>
            </div>
            <p>{{ chunk.content }}</p>
          </article>
        </div>
      </div>
    </article>

    <article id="stage-4" class="lab-panel generation-panel">
      <header class="panel-header">
        <span class="panel-icon" aria-hidden="true">
          <svg viewBox="0 0 24 24" fill="none">
            <path d="M12 3 9.8 8.8 4 11l5.8 2.2L12 19l2.2-5.8L20 11l-5.8-2.2Z" />
          </svg>
        </span>
        <div class="panel-heading">
          <h2>答案生成</h2>
          <p>将召回分块作为上下文交给 Qwen。</p>
        </div>
        <span class="step-chip">04</span>
      </header>
      <div class="panel-body">
        <p class="generation-intro">
          使用当前问题、候选 TopK、最终 TopN 和阈值完成检索，并生成带引用的答案。
        </p>
        <button class="action-button full-width" :disabled="isBusy" type="button" @click="ask">
          <span v-if="activeAction === 'ask'" class="loading-ring" aria-hidden="true"></span>
          <svg v-else viewBox="0 0 24 24" fill="none" aria-hidden="true">
            <path d="m5 12 4 4L19 6" />
          </svg>
          {{ activeAction === 'ask' ? '正在流式生成' : '运行完整 RAG' }}
        </button>

        <div class="answer-output" :class="{ empty: !answer }">
          <div class="answer-output-header">
            <span>GROUNDED ANSWER</span>
            <span>{{ activeAction === 'ask' ? 'STREAMING' : `${references.length} REFERENCES` }}</span>
          </div>
          <p>{{ answer || '运行完整 RAG 后，基于知识库的答案会显示在这里。' }}</p>
        </div>
        <section
          v-if="generationDiagnostics"
          class="generation-diagnostics"
          :class="`tone-${diagnosticsTone(generationDiagnostics)}`"
        >
          <div class="diagnostics-head">
            <span>{{ diagnosticsLabel(generationDiagnostics.answerStatus) }}</span>
            <strong>{{ generationDiagnostics.citationsValid ? '引用合法' : '引用需检查' }}</strong>
          </div>
          <p v-if="generationDiagnostics.failureMessage">
            {{ generationDiagnostics.failureMessage }}
          </p>
          <p>{{ generationDiagnostics.citationMessage }}</p>
          <div class="diagnostics-metrics">
            <span>引用 {{ generationDiagnostics.citedReferenceNumbers.join(', ') || '无' }}</span>
            <span>非法 {{ generationDiagnostics.invalidReferenceNumbers.join(', ') || '无' }}</span>
            <span>未用 {{ generationDiagnostics.uncitedReferenceNumbers.join(', ') || '无' }}</span>
          </div>
        </section>
        <div v-if="references.length" class="reference-line">
          <span v-for="(item, index) in references" :key="item.id"
            >[{{ index + 1 }}] {{ item.source }} · chunk {{ item.chunkIndex }}</span
          >
        </div>
        <div class="prompt-preview" :class="{ empty: !promptPreview }">
          <div class="answer-output-header">
            <span>PROMPT PREVIEW</span>
            <span>{{ promptPreview ? 'VISIBLE' : 'WAITING' }}</span>
          </div>
          <pre>{{ promptPreview || '运行完整 RAG 后，这里会显示发送给模型的 system 和 user 消息。' }}</pre>
        </div>
      </div>
    </article>

    <article class="lab-panel evaluation-panel">
      <header class="panel-header">
        <span class="panel-icon" aria-hidden="true">
          <svg viewBox="0 0 24 24" fill="none">
            <path d="M4 19V5M4 19h16" />
            <path d="m8 15 3-4 3 2 4-6" />
          </svg>
        </span>
        <div class="panel-heading">
          <h2>检索评测集</h2>
          <p>用期望命中分块计算 recall，观察参数和过滤条件的影响。</p>
        </div>
        <span class="step-chip">EVAL</span>
      </header>
      <div class="panel-body">
        <div class="evaluation-grid">
          <article
            v-for="(testCase, index) in evaluationCases"
            :key="testCase.name"
            class="evaluation-case"
          >
            <div class="field">
              <label :for="`eval-name-${index}`">用例名称</label>
              <input :id="`eval-name-${index}`" v-model="testCase.name" type="text" />
            </div>
            <div class="field">
              <label :for="`eval-query-${index}`">评测问题</label>
              <textarea :id="`eval-query-${index}`" v-model="testCase.query" rows="2"></textarea>
            </div>
            <div class="expected-grid">
              <div class="field">
                <label :for="`eval-source-${index}`">期望来源</label>
                <input
                  :id="`eval-source-${index}`"
                  v-model="testCase.expectedChunks[0].source"
                  type="text"
                />
              </div>
              <div class="field">
                <label :for="`eval-chunk-${index}`">期望分块</label>
                <input
                  :id="`eval-chunk-${index}`"
                  v-model.number="testCase.expectedChunks[0].chunkIndex"
                  type="number"
                  min="0"
                />
              </div>
            </div>
          </article>
        </div>

        <button class="action-button full-width" :disabled="isBusy" type="button" @click="evaluateRetrieval">
          <span v-if="activeAction === 'evaluate'" class="loading-ring" aria-hidden="true"></span>
          <svg v-else viewBox="0 0 24 24" fill="none" aria-hidden="true">
            <path d="M4 12h5l2 7 4-14 2 7h3" />
          </svg>
          {{ activeAction === 'evaluate' ? '正在评测' : '运行检索评测' }}
        </button>

        <section v-if="evaluation" class="evaluation-results">
          <div class="evaluation-summary">
            <span
              ><strong>{{ evaluation.passedCases }}</strong> / {{ evaluation.totalCases }} passed</span
            >
            <span
              ><strong>{{ formatPercent(evaluation.averageRecall) }}</strong> avg recall</span
            >
          </div>
          <div class="result-list evaluation-result-list">
            <article
              v-for="result in evaluation.results"
              :key="result.name"
              class="result-item evaluation-result"
            >
              <div class="result-meta">
                <span class="result-rank" :class="{ failed: !result.passed }">
                  {{ result.passed ? '✓' : '!' }}
                </span>
                <span>{{ result.name }} · {{ result.matchedCount }}/{{ result.expectedCount }}</span>
                <strong class="score-badge">{{ formatPercent(result.recall) }}</strong>
              </div>
              <p>{{ result.query }}</p>
              <div class="expectation-lines">
                <span v-for="item in result.matchedExpectations" :key="`hit-${item}`" class="hit"
                  >命中 {{ item }}</span
                >
                <span v-for="item in result.missingExpectations" :key="`miss-${item}`" class="miss"
                  >缺失 {{ item }}</span
                >
              </div>
            </article>
          </div>
        </section>
      </div>
    </article>
  </section>
</template>
