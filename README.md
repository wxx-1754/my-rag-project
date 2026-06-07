# My RAG Project

一个用于学习 RAG 核心流程的 Vue 3 + Spring Boot 项目。当前版本刻意手写了文本分块、向量检索和 Prompt 拼接，方便观察每一步，而不是直接用 Advisor 隐藏流程。

## 技术栈

- JDK 21
- Spring Boot 3.5.13
- Spring AI 1.1.7
- Qwen `qwen-plus`
- Qwen `text-embedding-v4`（1024 维）
- `SimpleVectorStore` JSON 本地持久化
- Vue 3 + TypeScript + Vite

## 启动后端

先在阿里云百炼获取 API Key，然后在启动后端的终端中设置：

```bash
export DASHSCOPE_API_KEY=你的_API_Key
cd my-rag-backend
mvn spring-boot:run
```

后端默认运行在 `http://localhost:8080`。

## 启动前端

```bash
cd my-rag-frontend
npm install
npm run dev
```

访问 `http://127.0.0.1:5173`。Vite 会将 `/api` 请求代理到本地 Spring Boot。

Vue DevTools 浮层默认关闭。需要调试组件时，可使用 `VITE_ENABLE_DEVTOOLS=true npm run dev` 启用。

## 学习顺序

1. 测试 Qwen 对话接口，确认模型连接正常。
2. 录入一段文本，观察分块数量并生成向量。
3. 修改 Query Rewrite、Hybrid Search、Rerank、候选 TopK、最终 TopN、相似度阈值和元数据过滤条件，单独观察检索结果。
4. 运行检索评测集，查看期望分块是否被召回。
5. 执行完整 RAG，对照回答、引用分块和 Prompt 预览。

## API

```text
POST /api/chat/test
POST /api/documents/preview
POST /api/documents/chunking/experiment
POST /api/documents/text
POST /api/documents/file
GET /api/documents
DELETE /api/documents/{documentId}
POST /api/retrieval/search
POST /api/retrieval/evaluate
POST /api/rag/chat
POST /api/rag/chat/stream
DELETE /api/documents
```

向量数据默认保存在 `my-rag-backend/data/vector-store.json`。更换 Embedding 模型或向量维度后，需要删除旧索引并重新入库。

## 当前分块策略

当前使用项目内手写分块器，并不是 Spring AI 的默认 `TokenTextSplitter`。请求可通过 `chunkingStrategy` 指定策略；不传时保持旧行为，默认使用句子边界分块：

- `SENTENCE`：默认策略。每块最多 500 个字符，相邻块重叠 100 个字符；会从最大长度向前寻找换行、中文句号/问号/感叹号或英文句末，尽量避免从句子中间截断。
- `FIXED_CHAR`：固定长度字符窗口，例如每 500 个字符切一块，不寻找自然边界，适合作为 baseline。
- `FIXED_STRING`：按请求中的 `chunkSeparator` 固定字符串切分，例如 `\n\n`、`---`、`===`。后端会把 `\\n` 解析成真实换行，方便在前端输入框中配置；如果没有传分隔符，默认按空行 `\n\n` 切分。
- `MARKDOWN`：优先按 Markdown 标题、段落和列表切分，并把标题路径保留到正文分块里，便于检索时看到结构上下文。
- `TOKEN_ESTIMATE`：按本地启发式估算 token 数后打包句子。中文字符近似按 1 token 计算，英文/数字连续片段按约 4 字符 1 token 估算；这是可观察实验口径，不等同于模型服务端真实 tokenizer。
- 页面可以为每次文档单独调整分块大小和重叠量。
- “只预览分块”不会调用 Embedding，也不会写入向量库，可用于反复比较策略。
- “确认并写入向量库”才会为每个块生成向量并持久化。

入库后，每个块都会保存原文和以下元数据：`documentId`、`source`、`chunkIndex`、`chunkingStrategy`、`chunkUnit`、`chunkSeparator`、`chunkSize`、`chunkOverlap`、`characterCount`、`estimatedTokenCount`、`contentHash`、`ingestedAt`、`fileName`、`mediaType`。检索返回的是块，不是整篇原文；块正文会作为上下文进入最终 Prompt。

知识库现在可以通过 `GET /api/documents` 查看已入库文档索引。索引从向量分块元数据派生，展示 `documentId`、来源、chunk 数、字符数、估算 token 数、分块参数、内容 hash 和入库时间。`DELETE /api/documents/{documentId}` 会按文档删除内存向量、关键词目录和持久化快照；`DELETE /api/documents` 仍然清空整个知识库。

除直接粘贴文本外，`POST /api/documents/file` 支持上传 `.md`、`.txt` 和 PDF。Markdown 与纯文本按 UTF-8 读取，PDF 使用 PDFBox 做简单文本抽取，然后复用同一套分块、向量化和元数据写入流程。重复入库时，后端会按正文 SHA-256 `contentHash` 复用已有文档，避免产生重复 chunk；如果请求中设置 `replaceExisting=true`，则会先删除相同 `source` 的旧文档，再写入新版本。

`POST /api/documents/chunking/experiment` 可对同一篇文章自动运行分块策略对比实验。它会在临时内存向量库中分别比较固定字符、句子边界、Markdown 标题、Token 估算、大块小重叠、小块大重叠，不会污染正式知识库快照；每个变体返回分块统计、召回结果和基于该变体召回上下文生成的答案。

`SimpleVectorStore` 运行时数据保存在 JVM 内存中，JSON 只是启动加载和入库保存使用的快照。不要在后端运行期间手工修改 JSON；需要清空时，请使用页面的“清空知识库”或调用 `DELETE /api/documents`。当检索不到任何分块时，RAG 接口会直接返回“根据当前知识库无法确定”，不会继续调用聊天模型，并在 `diagnostics` 中说明更具体的原因，例如知识库为空、相似度阈值过高或当前过滤条件没有命中。

## 当前检索实验能力

- 检索请求支持按 `source` 和 `documentId` 做元数据过滤，用于观察“搜索范围”对召回的影响。
- Query Rewrite 可先把口语化问题改写成独立检索查询；页面会显示原问题和实际检索查询。
- Hybrid Search 会在向量召回之外加入轻量 BM25 风格关键词召回，再按向量分和关键词分融合排序。
- Rerank 会先取候选 TopK，再让模型对候选分块重新排序，最后只把最终 TopN 放入 Prompt。
- 检索结果会返回 `documentId`、`source`、`chunkIndex`、向量分、关键词分、融合分和重排分，方便定位具体命中的分块。
- 完整 RAG 响应会返回 `promptPreview`，展示检索链路、模型实际收到的 system 消息和 user 消息。
- 完整 RAG 响应会返回 `diagnostics`，用于后处理校验答案是否引用了合法的 `[1]`、`[2]` 编号，并标记答案不足时的可解释原因：知识库为空、阈值过高、最终 TopN 可能太小、检索命中但内容不足或没有命中。
- `POST /api/rag/chat/stream` 使用 SSE 推送 `meta`、`token` 和 `done` 事件，前端会逐字显示模型输出，最终 `done` 事件返回与普通 RAG 接口一致的完整响应和诊断信息。
- 检索评测接口使用一组问题和期望命中分块计算 recall，帮助判断当前分块、TopK、阈值和过滤条件是否能找回应该进入上下文的材料。

当前增强检索默认先取 10 个候选，再取 3 个最终分块进入 Prompt；向量和关键词融合时向量分权重默认是 0.7。
