// Selected exact source blocks from @deepseek-ai/dsh-mcp-client@0.3.0-rc.2.
// MIT, Copyright (c) 2026 DeepSeek; see assets/licenses/dsh-go-runtime-peers-MIT.txt.
import { isDeepStrictEqual } from 'node:util';
import { specTypeSchemas } from '@modelcontextprotocol/client';
import { isImageAdmissionError } from '@deepseek-ai/dsh-attachment';
import { assertSupportedJsonSchema } from '@deepseek-ai/dsh-tools';
import { HarnessError } from '@deepseek-ai/dsh-error';

var McpToolError = class extends HarnessError {
	code;
	constructor(message, code, options) {
		super(message, code, options);
		this.name = "McpToolError";
		this.code = code;
	}
};

/** Raster formats supported by the durable attachment vocabulary. */
const IMAGE_MEDIA_TYPES = [
	"image/png",
	"image/jpeg",
	"image/webp",
	"image/gif"
];
/** Canonical RFC 4648 base64, excluding whitespace and URL-safe aliases. */
const CANONICAL_BASE64 = /^(?:[A-Za-z0-9+/]{4})*(?:[A-Za-z0-9+/]{2}==|[A-Za-z0-9+/]{3}=)?$/;

/** Keep a supported advertised schema; unsupported MCP vocabulary falls back to JsonValue. */
function supportedOutputSchema(candidate) {
	if (candidate === void 0) return void 0;
	try {
		assertSupportedJsonSchema(candidate);
		return candidate;
	} catch {
		return;
	}
}
/**
* Adapt an upstream MCP tool to canonical values and durable image content.
* Registration, provider lifetime, deadlines, and transport belong to the caller.
* @param ctx - plugin context carrying optional attachment and model services.
* @param options - upstream tool fields and its raw-result callback.
* @returns the unregistered ToolRuntime definition.
*/
function createMcpToolDefinition(ctx, options) {
	const { name, rawName, description, inputSchema } = options;
	const projections = /* @__PURE__ */ new WeakMap();
	return {
		name,
		description,
		parameters: inputSchema,
		output: createOutput(rawName, supportedOutputSchema(options.outputSchema)),
		execute: createExecutor(ctx, options, projections),
		projectContent(exec, result) {
			const projection = projections.get(exec);
			if (projection === void 0) return void 0;
			projections.delete(exec);
			if (result.isError) return void 0;
			if (!isDeepStrictEqual(result.value, projection.value)) return void 0;
			return projection.content;
		}
	};
}
/** Build the canonical result schema and existing Native text projection. */
function createOutput(rawName, structuredSchema) {
	return {
		schema: {
			type: "object",
			properties: {
				content: {
					type: "array",
					items: {},
					description: "MCP content blocks in order. An image block is an Image when the program can read it; otherwise it is the raw MCP block."
				},
				structuredContent: structuredSchema ?? {}
			},
			required: structuredSchema === void 0 ? ["content"] : ["content", "structuredContent"],
			additionalProperties: false
		},
		render(_args, value) {
			return [{
				type: "text",
				text: extractText(value.content, rawName)
			}];
		}
	};
}
/**
* Invoke the caller-owned raw-result callback and prepare canonical content.
* MCP isError results reject before image storage so ToolRuntime records failure.
*/
function createExecutor(ctx, options, projections) {
	const { rawName, taskRequired } = options;
	return async (args, exec) => {
		if (taskRequired) throw new McpToolError(`Tool "${rawName}" requires task-based execution, which this bridge does not support`, "MCP_UNSUPPORTED_TASK_EXECUTION");
		const argsObj = typeof args === "object" && args !== null ? args : {};
		const parsed = specTypeSchemas.CallToolResult["~standard"].validate(await options.call(argsObj, exec));
		if (parsed.issues !== void 0) throw new McpToolError(`Tool "${rawName}" returned an invalid MCP result: ${parsed.issues.map((issue) => issue.message).join("; ")}`, "MCP_INVALID_RESULT");
		const result = parsed.value;
		const content = result.content;
		const text = extractText(content, rawName);
		if (result.isError === true) throw new McpToolError(text, "MCP_TOOL_ERROR");
		const value = {
			content,
			...result.structuredContent !== void 0 ? { structuredContent: result.structuredContent } : {}
		};
		if (!containsImage(content)) return value;
		const { content: projected, attachments } = await prepareImageProjection(ctx, exec, content, rawName);
		const admitted = attachments === void 0 ? value : {
			...value,
			content: content.map((block, index) => {
				const ref = attachments.get(index);
				return ref === void 0 || !isRecord(block) ? block : {
					...block,
					attachment: { ...ref }
				};
			})
		};
		projections.set(exec, {
			value: admitted,
			content: projected
		});
		return admitted;
	};
}
/** Whether an untrusted MCP content array contains a declared image block. */
function containsImage(content) {
	return content.some((value) => isRecord(value) && value.type === "image");
}
/** Narrow one JSON value to a string-keyed object. */
function isRecord(value) {
	return typeof value === "object" && value !== null && !Array.isArray(value);
}
/** Narrow a declared MIME string to the durable image vocabulary. */
function isImageMediaType(value) {
	return IMAGE_MEDIA_TYPES.includes(value);
}
/** Decode one projected image without accepting base64 aliases. */
function decodeImage(block) {
	if (!isImageMediaType(block.mimeType)) throw new Error("the declared media type is not PNG, JPEG, WebP, or GIF");
	if (!CANONICAL_BASE64.test(block.data)) throw new Error("the image data is not canonical base64");
	const data = Buffer.from(block.data, "base64");
	if (data.toString("base64") !== block.data) throw new Error("the image data is not canonical base64");
	return {
		data,
		mediaType: block.mimeType
	};
}
/**
* Resolve the active model route and durable store for an image-bearing result.
* @param ctx - plugin context with optional services.
* @param exec - exact tool execution whose agent supplies the latest route.
* @returns the attachment store after exact positive image-capability proof.
*/
async function resolveImageAdmission(ctx, exec) {
	const attachments = ctx.get("attachments");
	if (attachments === void 0) throw new Error("no attachment store is mounted");
	const routed = exec.agent?.session.requestHeader()?.config;
	const provider = routed?.provider ?? exec.agent?.options.provider;
	const model = routed?.model ?? exec.agent?.options.model;
	const llm = ctx.get("llm");
	if (provider === void 0 || model === void 0 || llm === void 0) throw new Error("the current model route could not be resolved");
	let info;
	try {
		info = await llm.resolveModelInfo(provider, model, exec.signal);
	} catch {
		throw new Error("the current model route could not be verified");
	}
	if (info.inputModalities === void 0 || !info.inputModalities.includes("image")) throw new Error(`model "${model}" does not declare image input`);
	if (exec.signal.aborted) throw new Error("the tool call was canceled before image storage");
	return attachments;
}
/** Stable diagnostic text for an image block that was not admitted. */
function imageDiagnostic(block, reason) {
	return `[image unavailable: ${block.mimeType ?? "unknown media type"}; ${reason}; raw image data remains available to programmatic callers]`;
}
/**
* Decode, preflight, and durably save one MCP result's ordered image batch.
* Any refusal projects every image as text while retaining the canonical raw
* value for programmatic callers.
* @returns the projected content and, after admission, each image's reference by content index.
*/
async function prepareImageProjection(ctx, exec, content, toolName) {
	const decoded = [];
	const validationErrors = /* @__PURE__ */ new Map();
	const imageIndexes = [];
	for (const [index, value] of content.entries()) {
		if (!isRecord(value) || value.type !== "image") continue;
		imageIndexes.push(index);
		try {
			decoded.push(decodeImage(value));
		} catch (error) {
			validationErrors.set(index, error.message);
		}
	}
	if (validationErrors.size > 0) return { content: projectContent(content, toolName, (block, index) => ({
		type: "text",
		text: imageDiagnostic(block, validationErrors.get(index) ?? "another image in the same result was invalid")
	})) };
	let attachments;
	try {
		attachments = await resolveImageAdmission(ctx, exec);
	} catch (error) {
		const reason = error.message;
		return { content: projectContent(content, toolName, (block) => ({
			type: "text",
			text: imageDiagnostic(block, reason)
		})) };
	}
	try {
		const refs = await attachments.saveImages(decoded);
		const byIndex = new Map(imageIndexes.map((index, offset) => [index, refs[offset]]));
		return {
			content: projectContent(content, toolName, (_block, index) => ({
				type: "image",
				attachment: byIndex.get(index)
			})),
			attachments: byIndex
		};
	} catch (error) {
		const reason = isImageAdmissionError(error) ? `image admission rejected the result: ${error.message}` : "durable image storage rejected the result";
		return { content: projectContent(content, toolName, (block) => ({
			type: "text",
			text: imageDiagnostic(block, reason)
		})) };
	}
}
/**
* Extract text from an MCP content array into a single string.
* - text blocks: join with '\n'
* - image/audio/resource blocks: replaced with a placeholder
*
* Policy-owned canonical-value replacements may omit fields required on the MCP wire.
*/
function extractText(mcpContent, toolName) {
	return projectContent(mcpContent, toolName).map((block) => block.text).join("\n");
}
/**
* Project ordered MCP blocks into the core content vocabulary.
* Text-like runs are newline-coalesced; admitted images split those runs at
* their original position.
*/
function projectContent(mcpContent, toolName, image = (block) => ({
	type: "text",
	text: imageDiagnostic(block, "this result was not admitted to durable model context")
})) {
	const projected = [];
	const text = [];
	const flushText = () => {
		if (text.length === 0) return;
		projected.push({
			type: "text",
			text: text.splice(0).join("\n")
		});
	};
	for (const [index, value] of mcpContent.entries()) {
		if (!isRecord(value)) {
			text.push("[unsupported MCP content block: expected an object]");
			continue;
		}
		const block = value;
		switch (block.type) {
			case "text":
				if (block.text !== void 0) text.push(block.text);
				break;
			case "image":
				flushText();
				projected.push(image(block, index));
				break;
			case "resource_link":
				if (block.name === void 0 || block.uri === void 0) text.push("[resource link unavailable: the MCP block is missing its name or URI]");
				else text.push(`Resource link: ${block.name} (${block.uri})`);
				break;
			case "audio":
				text.push(`[audio result unsupported: ${block.mimeType ?? "unknown media type"}; raw audio data remains available to programmatic callers]`);
				break;
			case "resource":
				text.push("[embedded resource unsupported; raw resource data remains available to programmatic callers]");
				break;
			default: text.push(`[unsupported MCP content type: ${block.type}]`);
		}
	}
	flushText();
	return projected.length > 0 ? projected : [{
		type: "text",
		text: `(${toolName} returned no model-visible content)`
	}];
}

export { createMcpToolDefinition };
