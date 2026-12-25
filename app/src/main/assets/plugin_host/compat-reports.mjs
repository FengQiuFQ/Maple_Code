import { pinnedModules } from './pinned-entry.mjs';

const ORIGINAL_INJECT = `const inject = [
	"tools",
	"commands",
	"subprocess",
	"jobs"
];`;
const ORIGINAL_APPLY = 'function apply(ctx, config) {';

// The original factory only defines tools. Select its stored-record callbacks,
// then return before the original apply can construct runners or locate CLIs.
function storedApply(spec, tables, names) {
  return `${ORIGINAL_APPLY}
  {
    const resolved = resolveConfig(config);
    const facility = ctx.get("storageDomain");
    if (!facility || typeof facility.open !== "function") throw new Error("Report storageDomain service is missing");
    const pending = Promise.resolve().then(() => facility.open(${spec}));
    pending.catch(() => {});
    ctx.effect(() => () => { pending.then(handle => handle.close()).catch(() => {}); }, "stored report domain close");
    const domain = async () => {
      const handle = await pending;
      return Object.freeze({
        global: Object.freeze({ get: () => handle.global.get() }),
        table(name) {
          if (!${JSON.stringify(tables)}.includes(name)) throw new Error("Unsupported report table");
          const table = handle.table(name);
          return Object.freeze({ get: key => table.get(key) });
        }
      });
    };
    for (const tool of allTools(Object.freeze({ domain, config: resolved }))) {
      if (!${JSON.stringify(names)}.includes(tool.name)) continue;
      const required = tool.name === "score_badge";
      const registered = {
        ...tool,
        ...(required ? { description: "Generate a badge from an already stored score id." } : {}),
        parameters: {
          type: "object",
          properties: { id: { ...tool.parameters.properties.id,
            ...(required ? { minLength: 1, description: "Existing stored score id (sc_...)." } : {})
          } },
          additionalProperties: false,
          ...(required ? { required: ["id"] } : {})
        },
        isConcurrencySafe: () => true,
        execute(args, exec) {
          if (args === null || typeof args !== "object" || Array.isArray(args)
              || Object.keys(args).some(key => key !== "id")) {
            throw new Error("Stored reports accept only an id string");
          }
          const hasId = Object.hasOwn(args, "id");
          const id = hasId ? args.id : undefined;
          if ((hasId && typeof id !== "string")
              || (required && (typeof id !== "string" || id.trim() === ""))) {
            throw new Error("Stored reports accept only an id string");
          }
          return tool.execute(hasId ? { id } : {}, exec);
        }
      };
      ctx.effect(() => ctx.tools.register(registered), "stored report: " + tool.name);
    }
    return;
  }`;
}

export function reportsLoadHook(dir, manifest) {
  if (manifest.main !== './lib/index.js' || manifest.exports?.['.']?.default !== './lib/index.js') return;
  let digest, spec, tables, names;
  if (manifest.name === 'dsh-score' && manifest.version === '0.2.41') {
    digest = 'ec9fe583d8f26f39f0d538d475770a0fcd5043e0704efa8c9f90f663af4063be';
    spec = 'scoreDomainSpec';
    tables = ['scores', 'leaderboards'];
    names = ['score_report', 'score_badge'];
  } else if (manifest.name === 'dsh-test-drive' && manifest.version === '0.3.40') {
    digest = 'e3c071ce2bb2c19ff0c919a92935e671142871e0423bb17338ea2940c03fd14e';
    spec = 'driveDomainSpec';
    tables = ['runs', 'matrices'];
    names = ['drive_report'];
  } else return;
  return pinnedModules(dir, {
    'lib/index.js': { digest, replacements: [
      [ORIGINAL_INJECT, 'const inject = ["tools"];'],
      [ORIGINAL_APPLY, storedApply(spec, tables, names)],
    ] },
  });
}
