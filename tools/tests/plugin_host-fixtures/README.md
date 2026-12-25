The clipboard fixture is dsh-go-clipboard-toolbox 1.0.0 from its original npm
archive. Its package.json, lib/index.js and MIT LICENSE are retained. The six
example fixtures are unchanged runtime files from dsh-Go v2.3.3, commit
da15c4d81b3c56b58c070838898fcb7a3df33d73. Each retains its MIT LICENSE and
package metadata. Test-only runtime/ is a Maple fixture for services and
stdio cancellation. Tests copy packages into a temporary directory before
executing them; the checked-in fixtures are not modified by the host.

overlay/ is the unchanged web-only overlay example. Its stdio test checks
that the host reports no native registration. The runtime/ fixture exercises
actual native micro models, overlay leases, closing callbacks and cancellation.

Run from the repository root:

    node --test tools/tests/plugin_host.test.mjs

Node 24.5 or later is required for synchronous module declaration hooks.
