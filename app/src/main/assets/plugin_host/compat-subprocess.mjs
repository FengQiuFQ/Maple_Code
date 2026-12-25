// @deepseek-ai/dsh-subprocess@0.3.0-rc.2 selected export, MIT (DeepSeek).
// The host installs no proxy policy. Keep the upstream uninstalled state;
// the private helper retains the complete inherited-proxy overlay semantics.
import { createSubprocessEnvironment } from './subprocess-environment.mjs';

export const { scrubbedParentEnv } = createSubprocessEnvironment(() => process.env);
