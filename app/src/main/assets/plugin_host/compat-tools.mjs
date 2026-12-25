import { defineTool as typedTool } from './vendor/dsh-tools.mjs';
export * from './vendor/dsh-tools.mjs';
export { default } from './vendor/dsh-tools.mjs';

// Older entries can omit the output contract. Typed tools must compile and
// validate before calling the original execute callback, including batch writes.
export function defineTool(definition) {
  const schema = definition.output?.schema;
  if (schema === undefined) return definition;
  // Legacy output records use a bare object for an open dictionary. Only
  // normalize these output fields, never weaken a parameter declaration.
  const properties = { ...schema.properties };
  for (const [name, field] of Object.entries(properties)) {
    if (field?.type === 'object' && !Object.hasOwn(field, 'properties') && !Object.hasOwn(field, 'additionalProperties')) {
      properties[name] = { ...field, additionalProperties: true };
    }
  }
  return typedTool(schema.properties ? { ...definition, output: { ...definition.output, schema: { ...schema, properties } } } : definition);
}
export const defineTools = definitions => definitions;
