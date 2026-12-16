# Vue 3 + TypeScript + Vite

This template should help get you started developing with Vue 3 and TypeScript in Vite. The template uses Vue 3 `<script setup>` SFCs, check out the [script setup docs](https://v3.vuejs.org/api/sfc-script-setup.html#sfc-script-setup) to learn more.

Learn more about the recommended Project Setup and IDE Support in the [Vue Docs TypeScript Guide](https://vuejs.org/guide/typescript/overview.html#project-setup).

## Authentication

The frontend sends credentials as JSON to `POST /api/login`, stores the returned access token, and adds it to protected requests as `Authorization: Bearer <token>`. Configure `JWT_SECRET` for the backend with a secret of at least 32 bytes; tokens expire after one hour by default and can be configured with `JWT_EXPIRATION_SECONDS`.

## Resource APIs

All resource endpoints require the Bearer token and support `GET /api/{resource}`, `GET /api/{resource}/{id}`, `POST /api/{resource}`, `PUT /api/{resource}/{id}`, and `DELETE /api/{resource}/{id}`. Supported resources are `accounts`, `channels`, `edge-nodes`, `groovy-scripts`, `scheduled-tasks`, `task-attempts`, `tasks`, and `users`. Account passwords, node API keys, and user passwords are write-only and are never included in API responses. The UI provides list, search, create, update, and delete screens for these resources; node tools are managed from the Edge Nodes drawer, and task attempts are currently maintained through the API.

Successful responses return the data body directly (not wrapped in `{code,message,data}`). List responses use `{ items, total, page, pageSize }`, with `page` starting at 1. Query parameters use `page` and `pageSize`. Errors use HTTP status codes and `{ status, message }`.

Scheduled tasks are Groovy scripts executed by Quartz. In addition to CRUD, they support `POST /api/scheduled-tasks/{id}/toggle`, `POST /api/scheduled-tasks/{id}/run`, and `GET /api/scheduled-tasks/{id}/logs` (paginated). An enabled task stores its cron expression and time zone.

Node tools are managed from the Edge Nodes drawer. The drawer shows the node's live MCP tool list via `GET /api/edge-nodes/{id}/tools`, manages the global Groovy script library via `/api/groovy-scripts`, and can reconcile all active scripts to a node via `POST /api/edge-nodes/{id}/tools/sync`. Groovy script create/update/toggle/delete operations trigger asynchronous pushes to all nodes; the script library is global, not per-node. Tool scripts are trusted administrator code and require the same access restrictions as scheduled tasks.

The Groovy script editors for node tools and scheduled tasks use CodeMirror 6 with `codemirror-lang-groovy`. They provide Groovy syntax highlighting, line numbers, bracket matching, search, code folding, Tab indentation and the One Dark theme. Run `npm install` after pulling changes so the new editor dependencies are available locally.

Channels have an integer `weight` field that defaults to `5`.

Accounts belong to exactly one channel and one edge node. An edge node can hold many accounts across multiple channels; channels are derived from their accounts (there is no direct node-channel binding). Browser Profile paths are not edited manually: the node derives `${user.home}/.hunting/${accountNumber}_${channelKey}` from the account number and channel URL, and uses that directory as `--user-data-dir`. `accountNumber` and `channelUrl` are immutable after creation; delete and recreate the record if either needs to change. A node runs only one account's task and one browser at a time. New Groovy scripts should use the `browser.withSession { page -> ... }` facade; the legacy `sessionManager` binding remains available for migrating scripts.
