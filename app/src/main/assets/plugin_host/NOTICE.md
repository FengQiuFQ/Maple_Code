The files in native/ are the native protocol subset of dsh-go-bridge 0.5.0,
from dsh-Go v2.3.3, commit da15c4d81b3c56b58c070838898fcb7a3df33d73.
That package declares MIT in its package.json. Copyright (c) 2026 DSH-TUI
(ccch1mneyyy). See LICENSE.dsh-go. They are preserved separately from the
Maple Code stdio adapter. No separate DSH engine, web client, account or
terminal service is started.

vendor/ contains unmodified MIT runtime entries, verified against the SHA-512
integrities in dsh-Go v2.3.3 runtime/locks/dsh-0.3.0-rc.2/package-lock.json.
For @deepseek-ai/{cordis 4.2.1, cosmokit 1.10.1} and the following
@deepseek-ai/dsh-* packages at 0.3.0-rc.2, lib/index.js is saved as <name>.mjs:
atomic-write, attachment, brand, commands, compaction, error, fs, timeout, scope, session, session-data,
session-projection, session-store, skill, llm, storage, storage-domain, tools, typert-protocol,
util-crypto, util-values, web, web-fetch-http, web-deepseek-api. The tools bundle also includes lib/shared-DQyaYz78.js
and the public /pipeline entry lib/pipeline.js as dsh-tools-pipeline.mjs.
vendor/dsh-llm/ contains the same release's lib/types/{message,request-images,error}.js
for the public /message entry. @deepseek-ai/schemastery 3.20.1 supplies
lib/index.mjs and lib/index.cjs. js-yaml 4.3.3 supplies dist/js-yaml.mjs.
compat-tools.mjs re-exports @deepseek-ai/dsh-tools and preserves the legacy
definitions without a typed output contract.
For typed tools the loader delegates output validation and projection to the
pinned ToolExecutionPipeline in shared-DQyaYz78.js. compat-credentials.mjs
adapts credentialRef, credentialKey, normalizeApiKey and context-only
resolveCredentialRef from dsh-credentials lib/index.js;
compat-session-title.mjs contains the three pure dsh-session-title normalization
functions. Both use the same 0.3.0-rc.2 lock and MIT license, not the providers.
compat-launch-environment.mjs adapts dsh-launch-environment from that lock:
only the launcher's locale and color flags are projected, with no ambient fallback.
compat-web.mjs supplies WebError to packages without the provider registry.
Web providers use the pinned dsh-web WebRuntime and the adapter in web-tools.mjs.
The fixed HTTP fetch provider uses Node's built-in fetch for its undici import.
compat-agent.mjs adapts only installModelSelection from dsh-agent lib/index.js
at the same lock, with guards for missing routes and legacy message sources.
compat-subprocess.mjs and subprocess-environment.mjs adapt scrubbedParentEnv
and the dsh-http-proxy child environment overlay from that lock. They expose
neither a process launcher nor a proxy service. See dsh-go-runtime-peers-MIT.txt.
compat-mcp-client.mjs retains createMcpToolDefinition and its helpers from
@deepseek-ai/dsh-mcp-client 0.3.0-rc.2 (same MIT license). Only the runtime of
local-mcp-manager 0.9.1 receives this fallback, using its own SDK for validation.
It starts no transports and supplies no credential service.
compat-home-paths.mjs binds resolveDshHome to the prepared private plugin home.
compat-skill-filesystem.mjs adapts FileSystemSkillProvider for explicitly
configured package directories only, without global roots or file watching.
The loader uses Cordis Fiber for iterator and asynchronous effect lifecycles.
See assets/licenses/dsh-go-*-MIT.txt. A module import provides its library
exports, not access to Maple Code accounts, transcripts, or inference keys.

vendor/dsh-storage-json.mjs is adapted from the same pinned MIT runtime
(@deepseek-ai/dsh-storage-json 0.3.0-rc.2, lib/index.js). The permission
runtime blocks FileHandle.sync(): use O_SYNC where available, verify the
temporary file length, and keep atomic rename. Directory fsync is skipped
under that runtime; crash durability is not guaranteed.

native-adapter.mjs adapts the same protocol to local JSONL requests. It uses
the upstream validators, health accounting, storage, feed revisions and
hook runtime. storage.js skips fsync under Node's permission model, which
blocks that API even for an allowed file; the temporary write and atomic
rename remain. For the audited dsh-go-study 0.4.1 and dsh-selfnote 0.16.27
store modules only, atomic-store-fs.mjs uses O_SYNC on Linux and verifies
temporary write lengths before their own rename. Windows replay checks the
write and size, not power-loss durability. For dsh-go-imagegen 0.7.5 only,
vendor-store-fs.mjs uses the same strategy for lib/vendors.mjs's exclusive
private temporary file. Other modules use the regular fs API.
Host services that are not connected are reported explicitly.

Maple Code adds the market's composer.banner extension in native/banner.js and
the registration, manifest and limits hooks in core.js, manifest.js and limits.js.
It shares the upstream feed lifecycle and effect validation; it is not a surface
from the dsh-Go v2.3.3 snapshot.

Digest-locked import adaptations (installed files remain unchanged):
- dsh-usage-dock 1.0.0 (MIT, Copyright (c) 2026 dsh-plan-usage contributors):
  skip web-only strip callbacks after a successful native settings update if
  the web service was absent at startup.
- dsh-go-presetboard 1.0.1 (MIT, Copyright (c) 2026 moriro): surface
  failed edits and restore the last saved board in memory on write failure.
- dsh-go-exam-helper 1.7.15 (MIT, Copyright (c) 2026 aishenkiki): read the
  bound manual path from the form submission as well as legacy flat values.
- local-recall 0.1.1 (MIT, Copyright (c) 2026): resolve the bundled tool
  peer via ESM and summarize only the other sessions that actually exist.
- dsh-model-dial 0.2.0 (MIT, Copyright (c) 2026 dsh-model-dial contributors):
  prefer the current session window over cached route details when displaying
  the dial or restoring the read-only slider.
- local-mcp-manager 0.9.1 (MIT, Copyright (c) 2026 Aouky7): return an empty
  effect list for draft-only edits. In permission mode the store keeps the
  exclusive 0600 open and verifies the descriptor mode on POSIX before rename
  instead of calling the disabled fchmod. Windows does not verify POSIX modes.
- dsh-free-balance-display 0.1.0 (MIT, Copyright (c) 2026
  dsh-free-balance-display contributors): exclude check-in metadata from rows.
- dshgo-batch-requirements 1.0.1 (MIT per its manifest): use the registered
  panel actions, show the selected route and propagate cancellation and the
  submitted input. No session controller or third-party cloud account is added.
- dsh-go-printable-doc 1.1.0 (MIT, Copyright (c) 2026 aishenkiki):
  report an unperformed environment check when child processes are disabled.
  The host registers the original payload/SKILL.md and its package resources,
  not the copy deployed in the plugin's private home.
- dsh-go-skills-manager 1.0.8 (MIT, Copyright (c) 2026 shenysun and
  xiroic-x): use a plugin-private catalog, read the v2 form's bound key and
  report CLI unavailability instead of rejecting the first data callback.
- dsh-go-notes 1.0.1 (MIT, Copyright (c) 2026 the dsh-go-notes authors):
  keep notes.json in the plugin's private data directory, not its parent,
  and name the notes panel for refreshes triggered from the composer.
- dsh-go-memo 0.11.0 (MIT per its manifest, YG): accept the validated string
  delivered by a native save-message action in both original callbacks.
- dsh-gacha-calendar-go 0.13.1 (MIT, Copyright (c) 2026 EastMG):
  return an empty list for no-effect actions after a feed update or a no-op.
- dshgo-daily-brief 1.0.0 (MIT, Copyright (c) 2026 dshgo-daily-brief contributors):
  read the native control value when saving a topic.
- dsh-prompt-rewriter 1.14.0 (MIT, Copyright (c) 2026 dsh-prompt-rewriter contributors):
  mount the native handlers without web routes or slash commands. Only an
  explicitly granted draft rewrite may request the current conversation model.
- dsh-go-api-balance 0.7.9 (MIT, Copyright (c) 2026 miao):
  synchronize the exclusive temporary write and check its size before rename.
- dsh-local-history 0.1.5 (MIT, Copyright (c) 2026 DIONG39 and contributors),
  dshgo-continue 1.0.1 (MIT per manifest) and dsha-to-dshgo 0.2.0 (MIT,
  Copyright (c) 2026 384615666): separate archive preview from session writes
  and report missing session services before an unsupported operation starts.
- dsh-claude-move 0.4.30 (Apache-2.0): omit an undefined reason from new
  plan previews so the tool returns lossless JSON.
- dsh-transcript-import 0.1.0 and dshgo-transcript-import 0.1.11 (MIT,
  Copyright (c) 2026 parofufu, modifications by xuduanfeng for 0.1.11):
  expose only the original dry-run parsers, using the granted read-only files.
- dsh-compact-manager 1.0.6 (MIT, Copyright (c) 2026 tony92921): use the
  original panel and policies with local settings and observed context.
- dsh-composer-history 0.8.32 (Apache-2.0): adapt the original history and
  search functions to explicit input and private storage, without browser hooks.
- dsh-session-sync 0.3.21 (Apache-2.0): preview merge and restore plans for
  supplied data without a Git process or access to stored conversations.
- @ccch1mneyyy/dsh-media 0.4.0 (MIT, Copyright (c) 2026 DSH Go contributors):
  inspect workspace references and prepare requests without sending them.
