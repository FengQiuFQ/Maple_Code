import { join } from 'node:path';
import { pinnedModules } from './pinned-entry.mjs';

export function transcriptLoadHook(dir, manifest) {
  const digest = new Map([
    ['dsh-transcript-import@0.1.0', '1590ad719f526f70f3237add9a8482e735996a989b9a9b228afcbf2101775889'],
    ['dshgo-transcript-import@0.1.11', 'd6d9b83c61cee8faaa062c505b9054cd480275085e13153fcbf260e1fd20f91d'],
  ]).get(manifest.name + '@' + manifest.version);
  if (!digest) return;
  // The internal text branch returns before turn planning and all upstream writers.
  return pinnedModules(dir, {
    'lib/plugin.js': { digest, replacements: [
      ["export const inject = ['tools', 'sessions', 'agents', 'attachments']", "export const inject = ['tools']"],
      ['确认无误后请用 dryRun=false 重新调用。', ''],
      ['正式导入前需要用户提供本地路径（files 参数），或明确跳过（allowMissingAttachments=true）。', ''],
      ["const PLUGIN_NAME = 'dsh-transcript-import'",
        `import { transcriptTextSnapshot } from ${JSON.stringify(import.meta.url)};\nconst PLUGIN_NAME = 'dsh-transcript-import'`],
      ['const recordFile = await pickRecordFile(filePath)\n  let transcript',
        'const recordFile = await pickRecordFile(filePath)\n  let __mapleSource\n  let transcript'],
      ['transcript = fromMarkdownExport(markdown, dirname(recordFile), warnings)',
        '__mapleSource = markdown\n    transcript = fromMarkdownExport(markdown, dirname(recordFile), warnings)'],
      ['transcript = detectAndNormalize(document, warnings)',
        '__mapleSource ??= document\n    transcript = detectAndNormalize(document, warnings)'],
      ['const turns = planTurns(transcript.messages, warnings)',
        'if (args.__mapleTextSnapshot === true) return transcriptTextSnapshot(__mapleSource, transcript, args)\n  const turns = planTurns(transcript.messages, warnings)'],
      ...(manifest.name === 'dshgo-transcript-import' ? [[
        'document = fromChatboxJsonl(text, warnings)',
        '__mapleSource = text\n      document = fromChatboxJsonl(text, warnings)',
      ]] : []),
      ...(manifest.name === 'dsh-transcript-import' ? [[
        'async function resolvePath(path        , exec     )                  {',
        "async function resolvePath(path, exec) {\n  if (path.startsWith('/')) return path",
      ]] : []),
    ] },
  });
}

// Only advertise arguments the preview branch consumes. Never forward a real
// workspace path, attachment paths, write options or a caller-supplied report.
export function prepareTranscriptTools(tools) {
  let importText;
  for (const def of tools.values()) {
    const batch = def.name === 'transcript_batch_import';
    if (!batch && def.name !== 'transcript_import') throw Error('Unsupported preview tool');
    const target = batch ? 'dir' : 'path';
    const properties = {
      [target]: batch ? { type: 'string', enum: ['transcripts'] }
        : { type: 'string', description: 'transcripts/<filename.json|filename.jsonl|filename.md>' },
      dryRun: { type: 'boolean', enum: [true] },
    };
    for (const key of batch ? ['only', 'skip', 'limit', 'extensions'] : ['title']) {
      if (def.parameters.properties[key]) properties[key] = def.parameters.properties[key];
    }
    def.description = batch
      ? 'Preview exported chats in transcripts/ with dryRun=true. No sessions or reports are written.'
      : 'Preview one exported chat in transcripts/ with dryRun=true. No session is written.';
    def.parameters = { type: 'object', properties, required: [target, 'dryRun'], additionalProperties: false };
    const execute = def.execute;
    if (!batch) importText = async (args, signal) => {
      signal?.throwIfAborted();
      if (!isRecord(args) || args.dryRun !== false ||
        Object.keys(args).some(key => !['path', 'dryRun', 'title'].includes(key)) ||
        (args.title !== undefined && typeof args.title !== 'string')) throw Error('Invalid transcript import arguments');
      if (!transcriptPath(args.path)) throw Error('Invalid transcript import path');
      const result = await execute({ ...args, path: join(import.meta.dirname, 'project', args.path), __mapleTextSnapshot: true }, { signal });
      signal?.throwIfAborted();
      return result;
    };
    def.execute = (args, exec) => {
      if (args.dryRun !== true) throw Error('Transcript preview requires dryRun=true');
      if (Object.keys(args).some(key => !Object.hasOwn(properties, key))) throw Error('Unsupported preview argument');
      const name = args[target];
      if (typeof name !== 'string' || (batch ? name !== 'transcripts'
        : !transcriptPath(name))) {
        throw Error('Invalid transcript preview path');
      }
      return execute({ ...args, [target]: join(import.meta.dirname, 'project', name) }, exec);
    };
  }
  return importText;
}

const isRecord = value => value !== null && typeof value === 'object' && !Array.isArray(value);
const transcriptPath = value => typeof value === 'string' && /^transcripts\/(?!\.)[^/\\:\u0000-\u001f\u007f]+\.(?:md|jsonl?)$/iu.test(value);
const metadata = ['id', 'createdAt', 'created_at', 'updatedAt', 'updated_at', 'timestamp', 'inserted_at'];
const emptyFields = ['reasoning', 'reasoning_content', 'reasoningContent', 'thinking', 'thought', 'notes', 'images', 'files', 'attachments', 'tool_calls'];

function fields(value, allowed, location) {
  if (!isRecord(value)) throw Error(`Invalid transcript object: ${location}`);
  for (const [key, item] of Object.entries(value)) {
    if (metadata.includes(key)) {
      if (item !== null && !['string', 'number'].includes(typeof item)) throw Error(`Invalid transcript metadata: ${location}.${key}`);
    } else if (emptyFields.includes(key)) {
      if (item !== null && item !== '' && !(Array.isArray(item) && item.length === 0)) throw Error(`Unsupported transcript content: ${location}.${key}`);
    } else if (!allowed.includes(key)) throw Error(`Unsupported transcript field: ${location}.${key}`);
  }
}

function body(value, location) {
  if (typeof value !== 'string' || value.trim().length === 0) throw Error(`Empty or invalid transcript text: ${location}`);
  return value;
}

function joinedText(parts, location) {
  const texts = parts.map((part, index) => body(part, `${location}[${index}]`));
  if (!texts.length || texts.some(text => text !== text.trim())) throw Error(`Uncertain transcript text boundaries: ${location}`);
  return texts.join('\n\n');
}

function jsonMessages(source) {
  fields(source, ['format', 'title', 'messages'], 'document');
  if (source.title !== undefined && typeof source.title !== 'string') throw Error('Invalid transcript title');
  if (source.format !== undefined && source.format !== 'dsh-transcript/1') throw Error('Unsupported transcript format');
  if (!Array.isArray(source.messages)) throw Error('Invalid transcript messages');
  return source.messages.map((message, index) => {
    const location = `messages[${index}]`;
    if (!isRecord(message)) throw Error(`Invalid transcript object: ${location}`);
    const role = typeof message.role === 'string' ? message.role.toLowerCase() : '';
    if (!['user', 'assistant'].includes(role)) throw Error(`Unsupported transcript role: ${location}`);
    let content;
    if (Array.isArray(message.fragments)) {
      fields(message, ['role', 'fragments'], location);
      const type = role === 'user' ? 'REQUEST' : 'RESPONSE';
      content = joinedText(message.fragments.map((fragment, part) => {
        fields(fragment, ['type', 'content'], `${location}.fragments[${part}]`);
        if (fragment.type !== type) throw Error(`Unsupported transcript fragment: ${location}`);
        return fragment.content;
      }), location);
    } else if (source.format === 'dsh-transcript/1') {
      fields(message, ['role', 'text'], location);
      content = body(message.text, location);
    } else {
      fields(message, ['role', 'content'], location);
      if (Array.isArray(message.content)) {
        content = joinedText(message.content.map((block, part) => {
          fields(block, ['type', 'text'], `${location}.content[${part}]`);
          if (!['text', 'input_text', 'output_text'].includes(block.type)) throw Error(`Unsupported transcript block: ${location}`);
          return block.text;
        }), location);
      } else content = body(message.content, location);
    }
    return { role, content };
  });
}

function chatboxMessages(text) {
  const messages = [];
  let sessions = 0, threads = 0;
  for (const line of text.split(/\r?\n/)) {
    if (!line.trim()) continue;
    let row;
    try { row = JSON.parse(line); } catch { throw Error('Invalid transcript JSONL row'); }
    fields(row, ['type', 'session', 'thread', 'message', 'role', 'content', 'text', 'contentParts', 'name', 'title', 'sessionId', 'meta', 'time'], 'row');
    if (['session', 'session/info', 'thread'].includes(row.type)) {
      if (row.type === 'thread' ? ++threads > 1 : ++sessions > 1) throw Error('Multiple transcript sessions or threads');
      fields(row, ['type', row.type === 'thread' ? 'thread' : 'session', 'name', 'title', 'sessionId', 'meta', 'time'], 'sessionRow');
      const info = row.type === 'thread' ? row.thread : row.session;
      if (info !== undefined) fields(info, ['name', 'title'], 'session');
      for (const value of [row.name, row.title, row.sessionId, info?.name, info?.title]) {
        if (value !== undefined && typeof value !== 'string') throw Error('Invalid transcript session title or ID');
      }
      if (row.meta !== undefined) fields(row.meta, [], 'meta');
      if (row.time !== undefined && !['string', 'number'].includes(typeof row.time)) throw Error('Invalid transcript session time');
      continue;
    }
    if (row.type !== undefined && row.type !== 'message') throw Error('Unsupported transcript JSONL row');
    let message = row;
    if (row.message !== undefined) {
      fields(row, ['type', 'message'], 'row');
      message = row.message;
      if (isRecord(message) && message.message !== undefined) {
        fields(message, ['message'], 'message');
        message = message.message;
      }
    }
    fields(message, ['type', 'role', 'content', 'text', 'contentParts'], 'message');
    if (message.type !== undefined && message.type !== 'message') throw Error('Unsupported transcript message type');
    if (!['user', 'assistant'].includes(message.role)) throw Error('Unsupported transcript role');
    const supplied = ['content', 'text', 'contentParts'].filter(key => message[key] !== undefined && message[key] !== null && message[key] !== '');
    if (supplied.length !== 1) throw Error('Ambiguous transcript message text');
    let content;
    if (supplied[0] === 'contentParts') {
      if (!Array.isArray(message.contentParts)) throw Error('Invalid transcript text parts');
      content = joinedText(message.contentParts.map(part => {
        fields(part, ['type', 'text'], 'contentPart');
        if (part.type !== 'text') throw Error('Unsupported transcript content part');
        return part.text;
      }), 'contentParts');
    } else content = body(message[supplied[0]], 'message');
    messages.push({ role: message.role, content });
  }
  return messages;
}

// Only accept plain exporter sections. The equality check below also rejects any body
// from which the upstream parser stripped a detail block, file link or other text.
function markdownMessages(source) {
  const sections = source.replace(/\r\n/g, '\n').split(/^## 对话[ \t]*$/m);
  if (sections.length !== 2 || !/^(?:# [^\n]+)?$/.test(sections[0].trim())) throw Error('Unsupported transcript header');
  const parts = sections[1].split(/^## (🧑 用户|🤖 AI)[ \t]*$/m);
  if (parts[0].trim()) throw Error('Unexpected transcript preamble');
  const messages = [];
  for (let index = 1; index < parts.length; index += 2) {
    const text = body(parts[index + 1], 'markdown').trim();
    if (/^\s*##?\s/m.test(text)) throw Error('Ambiguous transcript heading');
    messages.push({ role: parts[index] === '🧑 用户' ? 'user' : 'assistant', content: text });
  }
  return messages;
}

// Called only inside the pinned original runImport, before its lossy turn planner.
export function transcriptTextSnapshot(source, transcript, args) {
  const expected = transcript.kind === 'markdown-export' ? markdownMessages(source)
    : typeof source === 'string' ? chatboxMessages(source) : jsonMessages(source);
  if (!expected.length || expected.length > 500) throw Error('Transcript import requires 1 to 500 messages');
  if (transcript.warnings.length || transcript.messages.length !== expected.length) throw Error('Transcript normalization would omit messages');
  let bytes = 0;
  const messages = transcript.messages.map((message, index) => {
    if (message.role !== expected[index].role || message.text !== expected[index].content ||
      message.reasoning || message.notes.length || message.images.length || message.files.length) throw Error('Transcript normalization is not plain text');
    bytes += Buffer.byteLength(message.text, 'utf8');
    return { role: message.role, content: message.text };
  });
  if (bytes > 512 * 1024) throw Error('Transcript text exceeds 512 KiB');
  const firstLine = (messages.find(message => message.role === 'user') ?? messages[0]).content.trim().split('\n')[0];
  const derived = firstLine.length > 24 ? firstLine.slice(0, 24).replace(/[\uD800-\uDBFF]$/, '') + '…' : firstLine;
  const title = args.title?.trim() || transcript.title || derived;
  if (typeof title !== 'string' || title.length > 256) throw Error('Transcript title exceeds 256 UTF-16 code units');
  return { title, messages };
}
