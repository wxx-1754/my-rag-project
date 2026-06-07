export interface RetrievedChunk {
  id: string
  content: string
  documentId: string
  source: string
  chunkIndex: number
  score: number | null
  vectorScore: number | null
  keywordScore: number | null
  fusedScore: number | null
  rerankScore: number | null
}

export interface RetrievalResponse {
  originalQuery: string
  rewrittenQuery: string
  queryRewritten: boolean
  hybridSearch: boolean
  rerank: boolean
  candidateTopK: number
  finalTopK: number
  candidates: RetrievedChunk[]
  results: RetrievedChunk[]
  trace: string[]
}

export interface RagChatResponse {
  answer: string
  references: RetrievedChunk[]
  promptPreview: string
  retrieval: RetrievalResponse | null
  diagnostics: GenerationDiagnostics | null
}

export interface GenerationDiagnostics {
  answerStatus: string
  failureMessage: string
  citedReferenceNumbers: number[]
  invalidReferenceNumbers: number[]
  uncitedReferenceNumbers: number[]
  citationsValid: boolean
  citationMessage: string
}

export interface DocumentChunk {
  index: number
  content: string
  characterCount: number
  estimatedTokenCount: number
}

export type ChunkingStrategy =
  | 'FIXED_CHAR'
  | 'FIXED_STRING'
  | 'SENTENCE'
  | 'MARKDOWN'
  | 'TOKEN_ESTIMATE'

export interface ChunkPreviewResponse {
  chunkingStrategy: ChunkingStrategy
  chunkUnit: string
  chunkSeparator: string | null
  chunkSize: number
  chunkOverlap: number
  originalCharacterCount: number
  estimatedTokenCount: number
  chunks: DocumentChunk[]
}

interface IngestResponse {
  documentId: string
  chunkCount: number
  chunkingStrategy: ChunkingStrategy
  chunkUnit: string
  chunkSeparator: string | null
  chunkSize: number
  chunkOverlap: number
  chunks: DocumentChunk[]
  source: string
  contentHash: string
  duplicate: boolean
  replacedDocumentIds: string[]
}

export interface DocumentSummary {
  documentId: string
  source: string
  fileName: string
  mediaType: string
  contentHash: string
  ingestedAt: string
  chunkCount: number
  characterCount: number
  estimatedTokenCount: number
  chunkingStrategy: ChunkingStrategy
  chunkSize: number
  chunkOverlap: number
}

export interface DocumentDeleteResponse {
  documentId: string
  source: string
  deletedChunkCount: number
  message: string
}

export interface ChunkingExperimentVariant {
  name: string
  description: string
  chunkingStrategy: ChunkingStrategy
  chunkUnit: string
  chunkSeparator: string | null
  chunkSize: number
  chunkOverlap: number
  chunkCount: number
  averageCharacters: number
  averageEstimatedTokens: number
  chunks: DocumentChunk[]
  retrievedChunks: RetrievedChunk[]
  answer: string
  promptPreview: string
}

export interface ChunkingExperimentResponse {
  query: string
  topK: number
  similarityThreshold: number
  originalCharacterCount: number
  estimatedTokenCount: number
  variants: ChunkingExperimentVariant[]
}

export interface ExpectedChunk {
  source?: string
  documentId?: string
  chunkIndex?: number | null
}

export interface RetrievalEvaluationCase {
  name: string
  query: string
  expectedChunks: ExpectedChunk[]
}

export interface RetrievalEvaluationCaseResult {
  name: string
  query: string
  passed: boolean
  expectedCount: number
  matchedCount: number
  recall: number
  matchedExpectations: string[]
  missingExpectations: string[]
  retrievedChunks: RetrievedChunk[]
}

export interface RetrievalEvaluationResponse {
  totalCases: number
  passedCases: number
  averageRecall: number
  results: RetrievalEvaluationCaseResult[]
}

interface RetrievalFilters {
  source?: string
  documentId?: string
}

export interface RetrievalOptions {
  rewriteQuery: boolean
  rewriteContext?: string
  hybridSearch: boolean
  rerank: boolean
  candidateTopK: number
  finalTopK: number
}

async function post<T>(url: string, body: unknown): Promise<T> {
  const response = await fetch(url, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  })

  const payload = await response.json().catch(() => ({}))
  if (!response.ok) {
    throw new Error(payload.message ?? `请求失败：${response.status}`)
  }
  return payload as T
}

async function postForm<T>(url: string, body: FormData): Promise<T> {
  const response = await fetch(url, {
    method: 'POST',
    body,
  })

  const payload = await response.json().catch(() => ({}))
  if (!response.ok) {
    throw new Error(payload.message ?? `请求失败：${response.status}`)
  }
  return payload as T
}

async function postStream(
  url: string,
  body: unknown,
  handlers: {
    onMeta?: (payload: RagChatResponse) => void
    onToken?: (text: string) => void
    onDone?: (payload: RagChatResponse) => void
  },
) {
  const response = await fetch(url, {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(body),
  })

  if (!response.ok || !response.body) {
    const payload = await response.json().catch(() => ({}))
    throw new Error(payload.message ?? `请求失败：${response.status}`)
  }

  const reader = response.body.getReader()
  const decoder = new TextDecoder()
  let buffer = ''
  while (true) {
    const { value, done } = await reader.read()
    buffer += decoder.decode(value ?? new Uint8Array(), { stream: !done })
    const events = buffer.split('\n\n')
    buffer = events.pop() ?? ''
    for (const eventBlock of events) {
      handleSseEvent(eventBlock, handlers)
    }
    if (done) {
      if (buffer.trim()) handleSseEvent(buffer, handlers)
      break
    }
  }
}

function handleSseEvent(
  eventBlock: string,
  handlers: {
    onMeta?: (payload: RagChatResponse) => void
    onToken?: (text: string) => void
    onDone?: (payload: RagChatResponse) => void
  },
) {
  const lines = eventBlock.split('\n')
  const eventName = lines
    .find((line) => line.startsWith('event:'))
    ?.slice('event:'.length)
    .trim()
  const data = lines
    .filter((line) => line.startsWith('data:'))
    .map((line) => line.slice('data:'.length).trimStart())
    .join('\n')
  if (!eventName || !data) return
  const payload = JSON.parse(data)
  if (eventName === 'meta') handlers.onMeta?.(payload as RagChatResponse)
  if (eventName === 'token') handlers.onToken?.((payload as { text?: string }).text ?? '')
  if (eventName === 'done') handlers.onDone?.(payload as RagChatResponse)
}

async function get<T>(url: string): Promise<T> {
  const response = await fetch(url)
  const payload = await response.json().catch(() => ({}))
  if (!response.ok) {
    throw new Error(payload.message ?? `请求失败：${response.status}`)
  }
  return payload as T
}

function retrievalBody(
  query: string,
  similarityThreshold: number,
  filters: RetrievalFilters = {},
  options?: RetrievalOptions,
) {
  return {
    query,
    topK: options?.finalTopK,
    similarityThreshold,
    source: filters.source?.trim() || undefined,
    documentId: filters.documentId?.trim() || undefined,
    rewriteQuery: options?.rewriteQuery,
    rewriteContext: options?.rewriteContext?.trim() || undefined,
    hybridSearch: options?.hybridSearch,
    rerank: options?.rerank,
    candidateTopK: options?.candidateTopK,
    finalTopK: options?.finalTopK,
  }
}

async function remove<T>(url: string): Promise<T> {
  const response = await fetch(url, { method: 'DELETE' })
  const payload = await response.json().catch(() => ({}))
  if (!response.ok) {
    throw new Error(payload.message ?? `请求失败：${response.status}`)
  }
  return payload as T
}

export const ragApi = {
  testChat(message: string) {
    return post<{ answer: string }>('/api/chat/test', { message })
  },
  previewChunks(
    source: string,
    content: string,
    chunkingStrategy: ChunkingStrategy,
    chunkSeparator: string,
    chunkSize: number,
    chunkOverlap: number,
  ) {
    return post<ChunkPreviewResponse>('/api/documents/preview', {
      source,
      content,
      chunkingStrategy,
      chunkSeparator: chunkingStrategy === 'FIXED_STRING' ? chunkSeparator : undefined,
      chunkSize,
      chunkOverlap,
    })
  },
  ingestText(
    source: string,
    content: string,
    chunkingStrategy: ChunkingStrategy,
    chunkSeparator: string,
    chunkSize: number,
    chunkOverlap: number,
    replaceExisting: boolean,
  ) {
    return post<IngestResponse>('/api/documents/text', {
      source,
      content,
      chunkingStrategy,
      chunkSeparator: chunkingStrategy === 'FIXED_STRING' ? chunkSeparator : undefined,
      chunkSize,
      chunkOverlap,
      replaceExisting,
    })
  },
  ingestFile(
    file: File,
    source: string,
    chunkingStrategy: ChunkingStrategy,
    chunkSeparator: string,
    chunkSize: number,
    chunkOverlap: number,
    replaceExisting: boolean,
  ) {
    const body = new FormData()
    body.append('file', file)
    if (source.trim()) body.append('source', source.trim())
    body.append('chunkingStrategy', chunkingStrategy)
    if (chunkingStrategy === 'FIXED_STRING') body.append('chunkSeparator', chunkSeparator)
    body.append('chunkSize', String(chunkSize))
    body.append('chunkOverlap', String(chunkOverlap))
    body.append('replaceExisting', String(replaceExisting))
    return postForm<IngestResponse>('/api/documents/file', body)
  },
  compareChunking(
    source: string,
    content: string,
    query: string,
    topK: number,
    similarityThreshold: number,
    generateAnswer = true,
  ) {
    return post<ChunkingExperimentResponse>('/api/documents/chunking/experiment', {
      source,
      content,
      query,
      topK,
      similarityThreshold,
      generateAnswer,
    })
  },
  clearKnowledgeBase() {
    return remove<{ message: string }>('/api/documents')
  },
  listDocuments() {
    return get<DocumentSummary[]>('/api/documents')
  },
  deleteDocument(documentId: string) {
    return remove<DocumentDeleteResponse>(`/api/documents/${encodeURIComponent(documentId)}`)
  },
  search(
    query: string,
    similarityThreshold: number,
    filters: RetrievalFilters = {},
    options?: RetrievalOptions,
  ) {
    return post<RetrievalResponse>(
      '/api/retrieval/search',
      retrievalBody(query, similarityThreshold, filters, options),
    )
  },
  evaluateRetrieval(
    cases: RetrievalEvaluationCase[],
    similarityThreshold: number,
    filters: RetrievalFilters = {},
    options?: RetrievalOptions,
  ) {
    return post<RetrievalEvaluationResponse>('/api/retrieval/evaluate', {
      cases,
      topK: options?.finalTopK,
      similarityThreshold,
      source: filters.source?.trim() || undefined,
      documentId: filters.documentId?.trim() || undefined,
      rewriteQuery: options?.rewriteQuery,
      rewriteContext: options?.rewriteContext?.trim() || undefined,
      hybridSearch: options?.hybridSearch,
      rerank: options?.rerank,
      candidateTopK: options?.candidateTopK,
      finalTopK: options?.finalTopK,
    })
  },
  ragChat(
    query: string,
    similarityThreshold: number,
    filters: RetrievalFilters = {},
    options?: RetrievalOptions,
  ) {
    return post<RagChatResponse>(
      '/api/rag/chat',
      retrievalBody(query, similarityThreshold, filters, options),
    )
  },
  ragChatStream(
    query: string,
    similarityThreshold: number,
    filters: RetrievalFilters = {},
    options: RetrievalOptions | undefined,
    handlers: {
      onMeta?: (payload: RagChatResponse) => void
      onToken?: (text: string) => void
      onDone?: (payload: RagChatResponse) => void
    },
  ) {
    return postStream(
      '/api/rag/chat/stream',
      retrievalBody(query, similarityThreshold, filters, options),
      handlers,
    )
  },
}
