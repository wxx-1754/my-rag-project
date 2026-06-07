# Agents Guide

## 项目快照

这是一个用于学习 RAG 核心流程的前后端分离项目。后端使用 Spring Boot + Spring AI + Qwen，前端使用 Vue 3 + TypeScript + Vite。产品目标不是做一个隐藏细节的聊天应用，而是做一个可观察、可调参、可定位问题的 RAG 实验工作台。

后续代理修改代码时，应优先保持“教学可见性”：模型连接、文本分块、向量入库、向量召回、Prompt 拼接、带引用回答这些阶段都应该能被单独观察和验证。

## 仓库结构

- `README.md`：启动方式、API 摘要和当前 RAG 行为说明。
- `PRODUCT.md`：用户画像、产品目标、设计原则和反向参考。
- `DESIGN.md`：前端视觉系统、布局、组件和动效约束。
- `my-rag-backend/`：Spring Boot 后端。
- `my-rag-frontend/`：Vue 3 前端。

## 后端说明

后端目录是 `my-rag-backend`，技术栈为 Java 21、Maven、Spring Boot 3.5.13、Spring AI 1.1.7。

关键文件：

- `src/main/java/com/wuxx/DemoApplication.java`：Spring Boot 启动入口。
- `src/main/java/com/wuxx/config/RagProperties.java`：`rag.*` 配置绑定。
- `src/main/java/com/wuxx/config/VectorStoreConfig.java`：创建并加载 `SimpleVectorStore`。
- `src/main/java/com/wuxx/config/QwenApiKeyGuard.java`：在调用模型前检查 Qwen API Key。
- `src/main/java/com/wuxx/service/TextChunker.java`：手写字符分块器，支持重叠和自然边界切分。
- `src/main/java/com/wuxx/service/KnowledgeBaseService.java`：分块预览、正式入库、元数据生成、向量库持久化和清空。
- `src/main/java/com/wuxx/service/RetrievalService.java`：应用 TopK 和相似度阈值，并将文档映射为召回分块。
- `src/main/java/com/wuxx/service/RetrievalEvaluationService.java`：运行检索评测集并计算 recall。
- `src/main/java/com/wuxx/service/RagService.java`：普通对话测试、RAG 检索、上下文拼接和答案生成。
- `src/main/java/com/wuxx/controller/*Controller.java`：REST API 入口。
- `src/main/java/com/wuxx/api/*.java`：请求和响应 record。

后端常用命令：

```bash
cd my-rag-backend
mvn test
mvn spring-boot:run
```

运行配置在 `my-rag-backend/src/main/resources/application.yml`。

当前重要默认值：

- 服务端口：`8080`
- Chat 模型：`qwen-plus`
- Embedding 模型：`text-embedding-v4`
- Embedding 维度：`1024`
- 向量库快照文件：`./data/vector-store.json`
- 默认分块大小：`500`
- 默认分块重叠：`100`
- 默认 TopK：`5`
- 默认相似度阈值：`0.5`

始终优先通过环境变量 `DASHSCOPE_API_KEY` 提供密钥。不要向源码、测试、文档或示例中新增真实 API Key、复制密钥或扩散疑似密钥值。

## 前端说明

前端目录是 `my-rag-frontend`，技术栈为 Vue 3、TypeScript、Vue Router、Pinia 和 Vite。

关键文件：

- `src/main.ts`：前端应用启动入口。
- `src/App.vue`：应用外壳、顶部栏和模型状态展示。
- `src/router/index.ts`：当前只有首页路由。
- `src/views/HomeView.vue`：主 RAG 工作台页面和状态编排。
- `src/api.ts`：后端 API 的类型化封装。
- `src/assets/base.css`：全局设计 token 和基础样式。
- `src/assets/main.css`：页面布局和组件样式。
- `vite.config.ts`：`/api` 代理配置，可用 `VITE_API_TARGET` 覆盖后端地址。

前端常用命令：

```bash
cd my-rag-frontend
npm install
npm run dev
npm run build
npm run lint
npm run format
```

默认 Vite 地址通常是 `http://127.0.0.1:5173`。Vue DevTools 默认关闭，只有需要调试组件时才使用：

```bash
VITE_ENABLE_DEVTOOLS=true npm run dev
```

## API 面

当前接口：

```text
POST   /api/chat/test
POST   /api/documents/preview
POST   /api/documents/text
DELETE /api/documents
POST   /api/retrieval/search
POST   /api/retrieval/evaluate
POST   /api/rag/chat
```

重要请求约束：

- `TextDocumentRequest.source` 和 `content` 不能为空。
- `chunkSize` 范围是 `100` 到 `4000`。
- `chunkOverlap` 至少为 `0`；服务层还要求它必须小于 `chunkSize`。
- `RetrievalRequest.query` 不能为空。
- `topK` 范围是 `1` 到 `20`。
- `similarityThreshold` 范围是 `0` 到 `1`。
- `RetrievalRequest.source` 和 `documentId` 是可选元数据过滤条件，空字符串应当视为未设置。

错误响应为 JSON 对象，包含 `message` 字段。

## RAG 数据流

1. `POST /api/chat/test` 只验证 Chat API，不访问知识库。
2. `POST /api/documents/preview` 只运行 `TextChunker`，不会调用 Embedding，也不会写入向量库。
3. `POST /api/documents/text` 会分块、创建 Spring AI `Document`、写入元数据、生成向量、加入 `SimpleVectorStore`，然后保存 JSON 快照。
4. `POST /api/retrieval/search` 会对 query 做向量化，应用 TopK、相似度阈值和可选元数据过滤，返回命中的分块。
5. `POST /api/retrieval/evaluate` 复用真实检索链路，用问题和期望分块计算每个评测用例的 recall。
6. `POST /api/rag/chat` 复用检索结果，拼接带编号的参考资料，再要求 Qwen 只根据参考资料回答，并返回 `promptPreview`。
7. 如果没有召回任何分块，`RagService` 会直接返回 `根据当前知识库无法确定。`，并且不会调用聊天模型。

每个入库分块当前保存这些元数据：`documentId`、`source`、`chunkIndex`、`chunkSize`、`chunkOverlap`、`characterCount`。

后端运行期间不要手工修改 `my-rag-backend/data/vector-store.json`。需要清空时，使用前端的“清空知识库”按钮或调用 `DELETE /api/documents`。

## 测试与验证

后端目前是主要自动化测试覆盖点：

```bash
cd my-rag-backend
mvn test
```

已有测试覆盖：

- `TextChunker` 的重叠切分和自然边界切分；
- 每次请求自定义分块参数；
- 清空知识库时删除内存数据并持久化空状态；
- 元数据过滤进入 `SearchRequest`；
- 检索评测的 recall 和过滤参数透传；
- 空召回时返回固定兜底答案，且不调用聊天模型；
- 有召回时返回包含参考资料的 Prompt 预览。

前端变更至少运行：

```bash
cd my-rag-frontend
npm run build
```

涉及 UI 的变更，还应启动页面并在桌面宽度和移动端宽度下检查主流程。视觉上保持 `DESIGN.md` 中定义的深色 AI 实验室工作台风格。

## 设计与交互约束

界面应保持紧凑、技术化、工作台感。不要把它做成营销首页。

遵循本项目的设计原则：

- 让每一步的数据流可见。
- 参数要靠近它影响的结果。
- 各阶段可以独立测试，不要强行阻塞流程。
- loading、成功、错误、空状态和清空状态要真实反映后端行为。
- 状态提示要同时使用文字和视觉标记，不能只依赖颜色。
- 保留清晰键盘焦点和 `prefers-reduced-motion` 支持。

避免大 Hero、装饰性霓虹渐变、玻璃拟态、过大的展示字体，以及隐藏 RAG 机制的交互。

## 实现约定

- 大改前先读 `README.md`、`PRODUCT.md` 和 `DESIGN.md`。
- 除非任务明确要求替换，否则保留当前手写 `TextChunker`。
- 后端 DTO 继续使用 Java record。
- Controller 保持薄层，业务逻辑放在 service。
- 前端请求统一维护在 `src/api.ts`。
- 前端界面文案保持中文，除非任务明确要求切换语言。
- 代码风格跟随现有项目：Java 使用 4 空格缩进，Vue/TypeScript 使用 2 空格缩进和单引号。
- 不要为很窄的学习功能引入过重抽象。
- 将 `SimpleVectorStore` JSON 视为本地开发快照，不要当作外部数据库。
- 如果更换 Embedding 模型或维度，需要说明旧向量数据必须清空并重新入库。

## 常见改动检查清单

修改分块逻辑时：

- 更新或新增 `TextChunkerTests`。
- 确认“预览分块”仍然不会调用 Embedding。
- 保持 `chunkOverlap < chunkSize` 的服务层约束。
- 如果默认值或语义变化，同步更新 README。

修改检索或 RAG Prompt 时：

- 同步检查 `RetrievalRequest` 和前端控制项。
- 同步检查 `RetrievalEvaluationService`，确保评测和真实检索仍走同一条链路。
- 除非明确改变产品行为，否则保留空召回兜底。
- 检查 `RagService` 中引用编号是否仍然正确。
- 检查 `promptPreview` 是否仍能解释实际发送给模型的 system/user 消息。
- 尽量补充无命中、低阈值或 Prompt 格式相关测试。

修改持久化时：

- 验证清空操作同时删除内存数据并保存空向量库快照。
- 保持 `VectorStoreConfig` 的启动加载逻辑和 `KnowledgeBaseService` 的写入逻辑一致。
- 避免在运行期间手工操作 JSON 快照。

修改前端 UI 时：

- API 类型和调用仍放在 `src/api.ts`。
- 保留四阶段流程：模型连接、文档入库、向量检索、答案生成。
- 检查 disabled、loading、toast、error 和 empty 状态。
- 检查 `900px` 以下的响应式布局。

## 已知注意点

- 后端配置当前存在 API Key 回退表达式。不要复制、展示或扩散疑似密钥值；优先通过环境变量管理本地运行配置。
- `SimpleVectorStore` 启动时加载到 JVM 内存，JSON 文件只是快照，不是实时外部存储。
- 检索返回的是分块，不是整篇原文。
- 前端仍保留一些 Vue 脚手架文件；除非任务要求清理，否则不要把新产品逻辑接到未使用的脚手架组件里。
