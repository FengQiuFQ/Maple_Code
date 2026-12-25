"""Original archive pins for remote access, web search, MCP and skill management."""

TRANSPORT_DEPENDENCY_PINS = [
    {
        "name": "ipaddr.js",
        "version": "2.3.0",
        "sri": "sha512-Zv/pA+ciVFbCSBBjGfaKUya/CcGmUHzTydLMaTwrUUEM2DIEO3iZvueGxmacvmN50fGpGVKeTXpb2LcYQxeVdg==",
        "archive": "work/plugin-dev/vendor23/ipaddr.js-2.3.0.tgz",
        "dependencies": {}
    },
    {
        "name": "parallel-web",
        "version": "1.3.0",
        "sri": "sha512-uCJxbjAU0ZMvXi0XHNSBY5B5r7SBAuTfYtkbiW+tQqRxAmq/FHZ/h57Q4zclnnX6CgTW+PQDk2NPH9Q7ULYbMw==",
        "archive": "work/plugin-dev/vendor23/parallel-web-1.3.0.tgz",
        "dependencies": {}
    },
    {
        "name": "eventsource-parser",
        "version": "3.1.0",
        "sri": "sha512-kJezFj9YFAMLeORyi7aCLxLbD5/qWMQnoMVlVPyHIll7lgRJCc3JVln9Vgl9nwQi0YkMnhdGTMNn7CkRRAptMg==",
        "archive": "work/plugin-dev/vendor23/eventsource-parser-3.1.0.tgz",
        "dependencies": {}
    },
    {
        "name": "@deepseek-ai/schemastery",
        "version": "3.20.0",
        "sri": "sha512-5jjK2uORfj3SK+mcoK+4gBCIDxuoL1mI3BQ5IDoAgRBQE98Znuxg6CBsyJAebuQY5iVbRfACFzggUg7qVW9B+Q==",
        "archive": "work/plugin-dev/vendor23/@deepseek-ai__schemastery-3.20.0.tgz",
        "dependencies": {
            "@standard-schema/spec": "^1.1.0",
            "@deepseek-ai/cosmokit": "~1.10.0"
        }
    },
    {
        "name": "@deepseek-ai/cosmokit",
        "version": "1.10.1",
        "sri": "sha512-Bt+qKeTm3T+07KAgycJ4CovtSOBeb3XVxqDGa6tKj/UR7qaw2qFeXvGEzdfziQ2pBNSEO21myoREMI6Yy4XyxA==",
        "archive": "work/plugin-dev/vendor23/cosmokit-1.10.1.tgz",
        "dependencies": {}
    },
    {
        "name": "@modelcontextprotocol/client",
        "version": "2.4.0",
        "sri": "sha512-LgrD2OphHuG12vfKFKz6SOnq7bKHQmhGJIAYdD+MZBn2npHEyry6uD8zvktodtl5CQM85MO0anUyD9JwmUmxww==",
        "dependencies": {
            "cross-spawn": "^7.0.5",
            "eventsource": "^3.0.2",
            "eventsource-parser": "^3.0.8",
            "jose": "^6.1.3",
            "pkce-challenge": "^5.0.0",
            "zod": "^4.2.0",
            "@modelcontextprotocol/core": "2.4.0"
        },
        "archive": "work/plugin-dev/vendor23/@modelcontextprotocol__client-2.4.0.tgz"
    },
    {
        "name": "@modelcontextprotocol/core",
        "version": "2.4.0",
        "sri": "sha512-z8QBKqdfXLPzkLQuG4xp8hrVEMm1PZ1IgxMN2sMbJiFiAKOWXnAzogXn2W4aqIBlP1ea6U5yiqVquvUNM1Cj6Q==",
        "dependencies": {
            "zod": "^4.2.0"
        },
        "archive": "work/plugin-dev/vendor23/@modelcontextprotocol__core-2.4.0.tgz"
    },
    {
        "name": "cross-spawn",
        "version": "7.1.2",
        "sri": "sha512-8BPK2r+sKWC8sDinRwLwrFMq2lXTBBwzYYEB9LiCznfMurOi4FOvQflq3XOLGG+HPdMSVpe+k/s96+AtDEOgPg==",
        "dependencies": {
            "path-key": "^3.1.0",
            "shebang-command": "^2.0.0",
            "which": "^2.0.1"
        },
        "archive": "work/plugin-dev/vendor23/cross-spawn-7.1.2.tgz"
    },
    {
        "name": "path-key",
        "version": "3.1.1",
        "sri": "sha512-ojmeN0qd+y0jszEtoY48r0Peq5dwMEkIlCOu6Q5f41lfkswXuKtYrhgoTpLnyIcHm24Uhqx+5Tqm2InSwLhE6Q==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/path-key-3.1.1.tgz"
    },
    {
        "name": "shebang-command",
        "version": "2.0.0",
        "sri": "sha512-kHxr2zZpYtdmrN1qDjrrX/Z1rR1kG8Dx+gkpK1G4eXmvXswmcE1hTWBWYUzlraYw1/yZp6YuDY77YtvbN0dmDA==",
        "dependencies": {
            "shebang-regex": "^3.0.0"
        },
        "archive": "work/plugin-dev/vendor23/shebang-command-2.0.0.tgz"
    },
    {
        "name": "shebang-regex",
        "version": "3.0.0",
        "sri": "sha512-7++dFhtcx3353uBaq8DDR4NuxBetBzC7ZQOhmTQInHEd6bSrXdiEyzCvG07Z44UYdLShWUyXt5M/yhz8ekcb1A==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/shebang-regex-3.0.0.tgz"
    },
    {
        "name": "which",
        "version": "2.0.2",
        "sri": "sha512-BLI3Tl1TW3Pvl70l3yq3Y64i+awpwXqsGBYWkkqMtnbXgrMD+yj7rhW0kuEDxzJaYXGjEW5ogapKNMEKNMjibA==",
        "dependencies": {
            "isexe": "^2.0.0"
        },
        "archive": "work/plugin-dev/vendor23/which-2.0.2.tgz"
    },
    {
        "name": "isexe",
        "version": "2.0.0",
        "sri": "sha512-RHxMLp9lnKHGHRng9QFhRCMbYAcVpn69smSGcq3f36xjgVVWThj4qqLbTLlq7Ssj8B+fIQ1EuCEGI2lKsyQeIw==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/isexe-2.0.0.tgz"
    },
    {
        "name": "eventsource",
        "version": "3.0.7",
        "sri": "sha512-CRT1WTyuQoD771GW56XEZFQ/ZoSfWid1alKGDYMmkt2yl8UXrVR4pspqWNEcqKvVIzg6PAltWjxcSSPrboA4iA==",
        "dependencies": {
            "eventsource-parser": "^3.0.1"
        },
        "archive": "work/plugin-dev/vendor23/eventsource-3.0.7.tgz"
    },
    {
        "name": "pkce-challenge",
        "version": "5.0.2",
        "sri": "sha512-vCc54+qyIfKC5e2UN28AZKElwqjLINgiIV3RKI8pDu93TjaAJoB3QrgMzEBouy8yOKsXVXdAinO1QArJf9x5WA==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/pkce-challenge-5.0.2.tgz"
    },
    {
        "name": "jose",
        "version": "6.3.1",
        "sri": "sha512-mk93iX+xGxYGLrE4ClUZQ7ejfBIr6BO8ZZJ0/sFHlMAA1lJJRkVTN1eOOf+OWHvX6d0yEAixxyPOE7P6oZhOEg==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/jose-6.3.1.tgz"
    },
    {
        "name": "commander",
        "version": "15.1.0",
        "sri": "sha512-cgnQ88TRrWcC7pVq46RzJVRMktu3W2RcbnoidnfBsl1bmDCBwJS/udcIZpKoCrbAYYaCqsz1yZCVIgbIaU3ddQ==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/commander-15.1.0.tgz"
    },
    {
        "name": "commander",
        "version": "13.1.0",
        "sri": "sha512-/rFeCpNJQbhSZjGVwO9RFV3xPqbnERS8MmIQzCtD/zl6gpJuV/bMLuN92oG3F7d8oDEHHRrujSXNUr8fpjntKw==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/commander-13.1.0.tgz"
    },
    {
        "name": "zod",
        "version": "4.6.7",
        "sri": "sha512-g8W2D2kU6a8untc053fX1uVBKzM7yqAxW/3zwk83+6RyF2+SKOuV+c0wBDhUwzV1PaGapmZH+rmcUzPf+3CGwg==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/zod-4.6.7.tgz"
    },
    {
        "name": "undici",
        "version": "8.10.0",
        "sri": "sha512-HvltHd7avK13QIw/oLe4qoOLyoVSoafqJ2jYOrtMRBkbYT31eiBQ8O0ehRKZiEZCMEyLFQNIADpgCWC5fALvYQ==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/undici-8.10.0.tgz"
    },
    {
        "name": "@deepseek-ai/schemastery",
        "version": "3.19.0",
        "sri": "sha512-bDXoYQa7ghAhmdYD5VPlzKxEzJV/aKkz5l4V5h1u06z8GAPN1ROewSjvR9WiXhpa52E9fng8lpH5QdCRIQgnyQ==",
        "dependencies": {
            "@standard-schema/spec": "^1.1.0",
            "@deepseek-ai/cosmokit": "~1.9.0"
        },
        "archive": "work/plugin-dev/vendor23/@deepseek-ai__schemastery-3.19.0.tgz"
    },
    {
        "name": "@deepseek-ai/cosmokit",
        "version": "1.9.0",
        "sri": "sha512-5O1S53mZiJyZYcvxxD0Qv1EY7qFPSxbGyD8CbVK6gw7W9FvcXZj2YIX1ZkOqyQQ3Xt2rFkZDHJv0+V3Zmmp8CA==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/@deepseek-ai__cosmokit-1.9.0.tgz"
    },
    {
        "name": "@modelcontextprotocol/server",
        "version": "2.4.0",
        "sri": "sha512-rgR9yxSaAJ+bcsi/XroT/S2AfPiIWloXAnrdfYSCms9ivVju0ishu/wW0J21Ho6+ZOR1r7RyeRbjiRuF87ix5Q==",
        "dependencies": {
            "zod": "^4.2.0",
            "@modelcontextprotocol/core": "2.4.0"
        },
        "archive": "work/plugin-dev/vendor23/@modelcontextprotocol__server-2.4.0.tgz"
    },
    {
        "name": "dsh-einvoice",
        "version": "0.3.2",
        "sri": "sha512-N+OgqiC5ZXtxpzEyQGTJNQ9U1iI/eCRxyfXOOzy/X7KZcOm9kWYXoVHzTdG5j20CUojM0o4c0TEsy0h0yNg5Mw==",
        "dependencies": {
            "fast-xml-parser": "5.11.2",
            "fflate": "0.8.3",
            "zod": "4.4.3"
        },
        "archive": "work/plugin-dev/vendor23/dsh-einvoice-0.3.2.tgz"
    },
    {
        "name": "dsh-bankrec",
        "version": "0.2.2",
        "sri": "sha512-GIlRsvRfrTIVP5vOsCxFrr533f+B41snYGWKkS5hhUg/gqRqB3WEI9HgTG6i8yhgxdLcYHttmb26gwAzxNALGg==",
        "dependencies": {
            "fast-xml-parser": "5.11.2",
            "fflate": "0.8.3",
            "zod": "4.4.3"
        },
        "archive": "work/plugin-dev/vendor23/dsh-bankrec-0.2.2.tgz"
    },
    {
        "name": "dsh-ap-three-way",
        "version": "0.2.3",
        "sri": "sha512-3mG/n4dIej3/ZD+SQuNNawiUdM4cLFyQd6MqtaIIo8QBrjrpzaCSQTuQn6YvazGHqC/7EmcMDPG3F0KtoScAyg==",
        "dependencies": {
            "fast-xml-parser": "5.11.2",
            "fflate": "0.8.3",
            "zod": "4.4.3"
        },
        "archive": "work/plugin-dev/vendor23/dsh-ap-three-way-0.2.3.tgz"
    },
    {
        "name": "dsh-travel-recon",
        "version": "0.2.2",
        "sri": "sha512-bMnF2ybIpVLDjSWIPnMuGc4QUF/wh1vmSpdGR5faLH+8/45A2T6SkQvkgRkq3dsvAKCkHZtQPBznxhksolv7jA==",
        "dependencies": {
            "fflate": "0.8.3",
            "xlsx": "0.18.5",
            "zod": "4.4.3"
        },
        "archive": "work/plugin-dev/vendor23/dsh-travel-recon-0.2.2.tgz"
    },
    {
        "name": "dsh-legal-intake",
        "version": "0.2.2",
        "sri": "sha512-4IWIa6ngQC+/4jzBITLu1eH+XfLrT2ruiKoW0IBwaZJKg6wswQ2ZzlsCEh2V3RWQBvOXIocuGvZWU1XoGmiqnw==",
        "dependencies": {
            "fflate": "0.8.3",
            "xlsx": "0.18.5",
            "zod": "4.4.3"
        },
        "archive": "work/plugin-dev/vendor23/dsh-legal-intake-0.2.2.tgz"
    },
    {
        "name": "dsh-legal-clause",
        "version": "0.2.3",
        "sri": "sha512-DweEyymsgBeZjJ1t5xc+0WFZbeet6SxVEYkcxKdTnlzskRo5SZ0sC+giScJvvO4tXH/avg19bbXtB14Wrh57EQ==",
        "dependencies": {
            "fflate": "0.8.3",
            "zod": "4.4.3"
        },
        "archive": "work/plugin-dev/vendor23/dsh-legal-clause-0.2.3.tgz"
    },
    {
        "name": "dsh-aqua-input-check",
        "version": "0.2.27",
        "sri": "sha512-uFzNH9Ok2OfPwYp+jWylFfEkYPncaL+2IwG5mrfx+SQymIdXIjLlhVxysSGhpc8e79uKU123tNLR+U2FDk86SA==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-aqua-input-check-0.2.27.tgz"
    },
    {
        "name": "dsh-archive-check",
        "version": "0.2.24",
        "sri": "sha512-WaKhzCWt2uHqmMwBynrorEiCMKPPTtVyHAmvXJkKOF6/79wMoZO8WW/I2LPgqLSVMU2n4ntJOo4DOhaSdUAeew==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-archive-check-0.2.24.tgz"
    },
    {
        "name": "dsh-bid-ca-precheck",
        "version": "0.2.24",
        "sri": "sha512-7O6EAgyPMkbbn5aGMtqBxK5MrbkW67yto2mJT2moL7O1xsbolH1L/hLvPqdSMmJoGiVN0NYohuJ9QMV4EuS19Q==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-bid-ca-precheck-0.2.24.tgz"
    },
    {
        "name": "dsh-bid-qual-check",
        "version": "0.2.23",
        "sri": "sha512-VHdKquFTi+bnhVsNx3KmmYG9WotKoj/JE5kWYJFjuMPH8gGDZuAFEDlsHfySiZ76lksaz80vrbWeQXHLs7doow==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-bid-qual-check-0.2.23.tgz"
    },
    {
        "name": "dsh-contract-stance",
        "version": "0.2.22",
        "sri": "sha512-pm0+TE4yLL5tK0VlA3JK/C/ZsL392UPQZN1ZU/lPpGZ7j6r5IuNpFwBE+tvvCbMafD2axYcL9kwbAK5vaywx4A==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-contract-stance-0.2.22.tgz"
    },
    {
        "name": "dsh-customs-doc-check",
        "version": "0.2.23",
        "sri": "sha512-lsFADHQCdHjWrwkd66brHq1pUz3Q1aFSb33eTg2bvZ1sQ6syqEBKLra98j8AbT58m7c2967uUvtQ76x2oiBfDg==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-customs-doc-check-0.2.23.tgz"
    },
    {
        "name": "dsh-demurrage-ledger",
        "version": "0.2.22",
        "sri": "sha512-aWVCMnL3UBQ4IYPMaUF+xgmPO5bMTRxGcHyzH8q7s3O6j5IyxaIuk2IeQZ87TS+6swyc3b8loPU9IolNRE5E1w==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-demurrage-ledger-0.2.22.tgz"
    },
    {
        "name": "dsh-drill-script-check",
        "version": "0.2.21",
        "sri": "sha512-wW2CCEvojS3PIs7FGo2OqfU06/5GYGP0nUvrOF5RDnHl3wLfSed1QOVtVfYQmYngRQeTsCMBi7dnkhKf1x2HeQ==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-drill-script-check-0.2.21.tgz"
    },
    {
        "name": "dsh-eia-guide-check",
        "version": "0.2.23",
        "sri": "sha512-Z+o5AZEZRycURl6WjlqoKulfqcNdIGcLSCgjNagIo4WdgmBtxZMh39nZKih8o2kNfV0vGrEhf4fzdHxFzCbe4w==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-eia-guide-check-0.2.23.tgz"
    },
    {
        "name": "dsh-emergency-plan",
        "version": "0.2.21",
        "sri": "sha512-v7KQCs/JonFAXhLr/8G+TzKz4QdCkFxvHKj4UT/mfPKVS1oNAbh4yNKmkELPqMfok1qKzWfhEmvF1bkjWrY5Ww==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-emergency-plan-0.2.21.tgz"
    },
    {
        "name": "dsh-essay-rubric-check",
        "version": "0.2.21",
        "sri": "sha512-3gBn5cbox1V6uJE8/WHxjorNd6duZKkNSeBHiaE9jrLsNoxvidrzDBoxoYuTkr2FHT9VM8MC2PtzBzwLRQV4SQ==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-essay-rubric-check-0.2.21.tgz"
    },
    {
        "name": "dsh-evidence-check",
        "version": "0.2.25",
        "sri": "sha512-Q1NZMsyRlmB8BL46/44nDWKiNG8tnIF3eaZMDmSrYe8Th4ou51/rTWkjxoOPN+yOwVWe6hB1SMxIRQeIj/UF/A==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-evidence-check-0.2.25.tgz"
    },
    {
        "name": "dsh-export-ctl-check",
        "version": "0.2.24",
        "sri": "sha512-hmOEbjQixX46RoULpiMxPl1Fdjmt4aWiv4LgeZI/9wvak65+ywRMhkw8SCjjE79Ppsc7+7Prt3WWQPpDT3z6/w==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-export-ctl-check-0.2.24.tgz"
    },
    {
        "name": "dsh-fmea-table-check",
        "version": "0.2.21",
        "sri": "sha512-nl2j0uq1QzqbncYcqYsQbBVK/v96NyhLrGCM4uTrGPFZx+yav/9y+14qdosNgL8bc/Fw60gjhy0dPgKejPgm2A==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-fmea-table-check-0.2.21.tgz"
    },
    {
        "name": "dsh-forecast-penalty",
        "version": "0.2.22",
        "sri": "sha512-WGt7Y7HOCySHfqRortwlKkr+60a+sX4xEJzI+FcRYj5EPpuAI2hcrdXsRloc/pXMnMtR1YhqR+JP9mBlZr5kcg==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-forecast-penalty-0.2.22.tgz"
    },
    {
        "name": "dsh-gongwen-flow-check",
        "version": "0.2.23",
        "sri": "sha512-53vdAkH5zd1qU4jjfY7fydvJcTSNs6wdunJr2tp3TkqYVjl3E8fHdzQPN0U301YYl1uAP436MUUVomHoqwOZAg==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-gongwen-flow-check-0.2.23.tgz"
    },
    {
        "name": "dsh-gongwen-word-check",
        "version": "0.3.3",
        "sri": "sha512-UiK4aCnyiLT6KQqfAKNwWbsjR5VJY2iEvCRmZMSJ7PbYnU8qw/ynPTKgDDYk5s3ocm4lJXLyAm8oG4HxcNnqaw==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-gongwen-word-check-0.3.3.tgz"
    },
    {
        "name": "dsh-guard-plan-qc",
        "version": "0.2.22",
        "sri": "sha512-C5ri/URcUVzGiXCkvC3awtLaJwOnHFL1BwOllos7sPOLpifN1RO5P769RUuU0lJtqmbqP5rfhMC/IebzUZ3p9Q==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-guard-plan-qc-0.2.22.tgz"
    },
    {
        "name": "dsh-hazchem-check",
        "version": "0.2.25",
        "sri": "sha512-18BnQ/AfxYXiUEDKariaMYalb3wS+aKAsw/u1ceJQGgipYjXNNsO5a17gNPeItqsoI0gQgyjp/zW7YxfvPKwzA==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-hazchem-check-0.2.25.tgz"
    },
    {
        "name": "dsh-hazplan-check",
        "version": "0.2.23",
        "sri": "sha512-ex6yrumUdnsdH1XD5/b3bfqqEjSk7fKZT8hqhKp1QNgQTs3tZxyDe9tIMvW5UWUYmRlz74pCFh3SDmmMY4PRZA==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-hazplan-check-0.2.23.tgz"
    },
    {
        "name": "dsh-hidden-risk-map",
        "version": "0.2.22",
        "sri": "sha512-3IFT6gLUz5nF+q6g5kncIO3vGhotP5qV4XbSYIj1HGmrdRZj8Sk8Pr35S63Ll1VXsSAEbrF4QRFOhN6F7HX47w==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-hidden-risk-map-0.2.22.tgz"
    },
    {
        "name": "dsh-hs-classify",
        "version": "0.2.23",
        "sri": "sha512-Huok7ahKm79aL0kYjnm4NPa87qnAbmX2PP4vQ8yxc6mGNmbDbPlqssNavrjumrG+PA+c/4uGxxOIfwWywIRbQw==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-hs-classify-0.2.23.tgz"
    },
    {
        "name": "dsh-icd-rule-check",
        "version": "0.2.25",
        "sri": "sha512-3g6jHmAO3aspfmhaFMhqrvi4GG3dDdgSRex7PvLckIK9eW9RKUVcnsLOIBckojWkkjYDBPTV07DH65vR1bVdQQ==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-icd-rule-check-0.2.25.tgz"
    },
    {
        "name": "dsh-lawcite-adapter",
        "version": "0.2.25",
        "sri": "sha512-T5ONAJqgrX5+TvF9QPCO/8aKHzN2d/9AvvKgemgVfghQA+sNPQiBdJlD+FWkWBI0pQ5flRhBdPNie8ZFdE1oog==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-lawcite-adapter-0.2.25.tgz"
    },
    {
        "name": "dsh-lc-doc-check",
        "version": "0.2.22",
        "sri": "sha512-1hwI7z1RfQvSwVIUEbclyPycmsZb9+vnZMl7uQQtYFfMUiAtqYD4kSnFhDfdMXex6HDeiDtO9f60vLRo4GZWLQ==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-lc-doc-check-0.2.22.tgz"
    },
    {
        "name": "dsh-learning-gap-check",
        "version": "0.2.21",
        "sri": "sha512-Za3veCeUyzgkyCGiRfJbIyQ5CAp1FrGGepjdQymPlZvVWHBx6Hl8BMWnMMWoWtUhdSSNxSt9YJ24slwg+bdW5Q==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-learning-gap-check-0.2.21.tgz"
    },
    {
        "name": "dsh-medrec-qc",
        "version": "0.2.24",
        "sri": "sha512-gHb7AgN5E/RmUzBRGwcdtyZAtR2bnQGBrQOwNGYs/qEg8iLDtN4WKxYHLjg0XTdg5AjtPaPStC3YYdUoRtR/5g==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-medrec-qc-0.2.24.tgz"
    },
    {
        "name": "dsh-nsfc-form-check",
        "version": "0.2.23",
        "sri": "sha512-HVs6UtvMaUQhZziQA5+kaVXXns0JjmSBLs7PIYtPrHpLaVQmxj1mnBuwkGfurBbZpuxW31VGdumfDJCkqo+GBQ==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-nsfc-form-check-0.2.23.tgz"
    },
    {
        "name": "dsh-nurse-record-check",
        "version": "0.2.24",
        "sri": "sha512-LzscMumZLje5D/zYKJu7NQpOPLCooLuE2vTSIXzOnFZxXQNTLVxHZQ2qADFJiE65bQdI+A6jWt0zpC3jV6z7sA==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-nurse-record-check-0.2.24.tgz"
    },
    {
        "name": "dsh-origin-rvc-check",
        "version": "0.2.24",
        "sri": "sha512-ovkooacQT2R7XP7nSrrEF7kL7jCSW/nCGE59yAqkqqoZu5EZuJoqFwURgvZK6W6A+I9w0arvRWbm8WHux3JD/g==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-origin-rvc-check-0.2.24.tgz"
    },
    {
        "name": "dsh-ota-review-check",
        "version": "0.2.23",
        "sri": "sha512-OhqD4quOfsJlXyvPETTdHvPDxQqLnVjaQtau7CeHDd6KdDDOzU8r0HXbF16tLSW2sGrq8vrIrPUh8Q53HjojBA==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-ota-review-check-0.2.23.tgz"
    },
    {
        "name": "dsh-paper-doc-adapter",
        "version": "0.2.21",
        "sri": "sha512-OBdgRp1KFkMqcwBR+CwghzWCqlVbJtoyEUixWu9oSG+nN8Qb/irDgFDD/RX7pfRe89l6IkaceW3MpZjAaoAErA==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-paper-doc-adapter-0.2.21.tgz"
    },
    {
        "name": "dsh-permit-report-check",
        "version": "0.2.25",
        "sri": "sha512-xmKB6oPD5/Cg/tuyo80R0okKmPbIhgFujo5j06UbiBQo3JfokePebmWBiFon9UCjqaESTsgf7FnR7YZK0+EsVg==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-permit-report-check-0.2.25.tgz"
    },
    {
        "name": "dsh-pipeline-check",
        "version": "0.2.20",
        "sri": "sha512-1kSL+0mBfQ/2fnHmf39sKwbUAzYEIFnKFIcxCbSGvLA9trZYEnErOkJ0XQs5E+zuWt9AQMB46MOZHnsxZ/kEYw==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-pipeline-check-0.2.20.tgz"
    },
    {
        "name": "dsh-pleading-draft",
        "version": "0.2.22",
        "sri": "sha512-XBLyZw/XjzsCEgMiWs9PnwDFM+DchFkrUCn9LtP5OxkM4nkjEZ/vV0Xp+EpR5VrMovJFD/yjRzl6AS0H4V9YCg==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-pleading-draft-0.2.22.tgz"
    },
    {
        "name": "dsh-policy-brief-draft",
        "version": "0.2.23",
        "sri": "sha512-JKW7eF2gKxahds3xAMeV2kPtKE7ADCP6KdGV3PsFrdwOe0FSF4K7PGolJkmwAVmBN2KQ1E9bnl39t7Utk7gg0A==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-policy-brief-draft-0.2.23.tgz"
    },
    {
        "name": "dsh-power-loss-split",
        "version": "0.3.10",
        "sri": "sha512-v42OSKqnHgLARmvAwytOwm/MeSlFVLAscKPfkoDaZO2u8dEGeTC7sSwx0/z1S77ZC02eepna+5a4MhCtq5eQTg==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-power-loss-split-0.3.10.tgz"
    },
    {
        "name": "dsh-power-ticket-check",
        "version": "0.2.21",
        "sri": "sha512-tdQYUvzyxmk7v/ay+0dhTuelhJlfkYASD5PU+Y5Rad2vy/9g2R/ZTajk/8/EQUqotfdwvyJLoKcRl8ZBhQZQtg==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-power-ticket-check-0.2.21.tgz"
    },
    {
        "name": "dsh-ppap-check",
        "version": "0.2.22",
        "sri": "sha512-xnzskvctHTFyd7yq1bWgPOKmbjYS1vhdgL+VB0n6AjnbQFXuSnUnFGPq4jwXIFdjjivf2g6NhlUPKTsHdglKYA==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-ppap-check-0.2.22.tgz"
    },
    {
        "name": "dsh-protest-deadline",
        "version": "0.2.22",
        "sri": "sha512-44prev5PFesPFPUh6R+QH7QAlwQd4+Hq8YrDOakHrtIEYW5EXPQmgy4SE9FTdRwC/FIphdis8/qlhDvdwaIqhg==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-protest-deadline-0.2.22.tgz"
    },
    {
        "name": "dsh-railway-window",
        "version": "0.2.20",
        "sri": "sha512-5YxErJVFaZAoPfCrrljoZVYcu4zmlb1NoCBkCGkbU+5+iWXyuoqY0BbnGTawGdW3iz+gqAvd43ZP9kfLy53nVw==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-railway-window-0.2.20.tgz"
    },
    {
        "name": "dsh-repair-order-qc",
        "version": "0.2.23",
        "sri": "sha512-REYd8OHNEQiLQ/Se/kfVIpirch5GrjcDqyn7A3DSf16RTsiW14DfFD+pnTkdXIv2vM9gx8EmEq74s1Xz2zx0Jg==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-repair-order-qc-0.2.23.tgz"
    },
    {
        "name": "dsh-review-reply-check",
        "version": "0.2.21",
        "sri": "sha512-i8F71+XTTQT6dpiiaR911EEKHt0jF2tBr+uW4v8riAqUk8/ujPI4J2m5CaqeIPbgJVK1bVTt0FreZhDLBVqzPQ==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-review-reply-check-0.2.21.tgz"
    },
    {
        "name": "dsh-rulefile-check",
        "version": "0.2.21",
        "sri": "sha512-ehi5kr3FhinGFKUfhyIgoPU2EDRdkXCJs3JkNFno3MMUCQraZXOp9mI/BA8vYIQ692//1d5YNEN/vy5LC4uAFQ==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-rulefile-check-0.2.21.tgz"
    },
    {
        "name": "dsh-safety-brief-check",
        "version": "0.2.21",
        "sri": "sha512-qKVt8oWZxDhbqyhQe8fI/YrPk5W1BaKJBGlarr7f0jjVBAaVXVyymlPKNomKd/91SXkzkm/sEMb+iVfKbd0jVg==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-safety-brief-check-0.2.21.tgz"
    },
    {
        "name": "dsh-site-log-check",
        "version": "0.3.12",
        "sri": "sha512-q/aCXfg0c+VRVvtX0lXDH+kyeCDxFiHclKH0rOz4NRMcD2DaQOK14PcYVpAxfCyRHsWljy6SK1PmaEvfrQBztg==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-site-log-check-0.3.12.tgz"
    },
    {
        "name": "dsh-soe-decision-check",
        "version": "0.2.26",
        "sri": "sha512-hU8f3w5BdP/CrXFMRn945M4GNc/Py2ydshi/f+r4no93lRoDlsiTsWXvMuJ/k91eOX1W1xgpkCmyeU2PRPo8Yg==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-soe-decision-check-0.2.26.tgz"
    },
    {
        "name": "dsh-soilwater-check",
        "version": "0.2.20",
        "sri": "sha512-WV3PaeA9tUbzJJHGGS8F1dKe7q6sYP345Q2NcvQKvFMx9oCZacLweEgps68zsekLg6CQrZJxJAC9YFqIPLP7AA==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-soilwater-check-0.2.20.tgz"
    },
    {
        "name": "dsh-sop-sync-check",
        "version": "0.2.20",
        "sri": "sha512-FmZgoMDfDbm3EDv0yq5r4SDnjcsplsvoh9A20WK3xq1DCl46wOesi/zt3AlrtVvBhQpAGd8WgiYm4srhwt/4Gg==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-sop-sync-check-0.2.20.tgz"
    },
    {
        "name": "dsh-spc-gbt-adapter",
        "version": "0.2.21",
        "sri": "sha512-PGJxXibtUxUifOrQkNo+u+O2GULLsVEI9IBywtA6kl0AqSBb5bLsqgsmJh6ub0/hkmW+GXyF4MIr6jPKUzSZpw==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-spc-gbt-adapter-0.2.21.tgz"
    },
    {
        "name": "dsh-tender-extract",
        "version": "0.2.24",
        "sri": "sha512-Hj8Rc7wFRl+yT0/DXuZjdE81USDnskPIssOUE9GES2JqZjhYfdI4ByynGYXI+8G5C1qlQ9kxSVWDjknUVkXFjw==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-tender-extract-0.2.24.tgz"
    },
    {
        "name": "dsh-tender-matrix",
        "version": "0.2.27",
        "sri": "sha512-ALjrxl6Zw5u29G+S6NpffoWRxRFiSBYHoqtMEgkNAd2L/m36kCdXrAk8WTp739wh9bgNV9PDKtGxXa36IZaAug==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-tender-matrix-0.2.27.tgz"
    },
    {
        "name": "dsh-warranty-calc",
        "version": "0.2.22",
        "sri": "sha512-/qjnHCpsXDUwDI5sx7DVec0o81t26eNKDs7x5LnTHtZLvc3raujcYyLCmeg/iIOCDhIEgppL59XyNFuq/Uekiw==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/dsh-warranty-calc-0.2.22.tgz"
    },
    {
        "name": "zod",
        "version": "4.4.3",
        "sri": "sha512-ytENFjIJFl2UwYglde2jchW2Hwm4GJFLDiSXWdTrJQBIN9Fcyp7n4DhxJEiWNAJMV1/BqWfW/kkg71UDcHJyTQ==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/zod-4.4.3.tgz"
    },
    {
        "name": "@modelcontextprotocol/sdk",
        "version": "1.32.2",
        "sri": "sha512-SWsVtH/0vULSQStoZ6xxH2K09Li8fXYTMC64ZeogCdpZ3XSi1eCPOByV1OpuJxuI3OcmHhosDWYyii07tpPsLw==",
        "dependencies": {
            "@hono/node-server": "^1.19.9 || ^2.0.5",
            "ajv": "^8.17.1",
            "ajv-formats": "^3.0.1",
            "content-type": "^1.0.5",
            "cors": "^2.8.5",
            "cross-spawn": "^7.0.5",
            "eventsource": "^3.0.2",
            "eventsource-parser": "^3.0.0",
            "express": "^5.2.1",
            "express-rate-limit": "^8.2.1",
            "hono": "^4.11.4",
            "jose": "^6.1.3",
            "json-schema-typed": "^8.0.2",
            "pkce-challenge": "^5.0.0",
            "raw-body": "^3.0.0",
            "zod": "^3.25 || ^4.0",
            "zod-to-json-schema": "^3.25.1"
        },
        "archive": "work/plugin-dev/vendor23/@modelcontextprotocol__sdk-1.32.2.tgz"
    },
    {
        "name": "ajv",
        "version": "8.18.0",
        "sri": "sha512-PlXPeEWMXMZ7sPYOHqmDyCJzcfNrUr3fGNKtezX14ykXOEIvyK81d+qydx89KY5O71FKMPaQ2vBfBFI5NHR63A==",
        "dependencies": {
            "fast-deep-equal": "^3.1.3",
            "fast-uri": "^3.0.1",
            "json-schema-traverse": "^1.0.0",
            "require-from-string": "^2.0.2"
        },
        "archive": "work/plugin-dev/vendor23/ajv-8.18.0.tgz"
    },
    {
        "name": "cors",
        "version": "2.8.5",
        "sri": "sha512-KIHbLJqu73RGr/hnbrO9uBeixNGuvSQjul/jdFvS/KFSIH1hWVd1ng7zOHx+YrEfInLG7q4n6GHQ9cDtxv/P6g==",
        "dependencies": {
            "object-assign": "^4",
            "vary": "^1"
        },
        "archive": "work/plugin-dev/vendor23/cors-2.8.5.tgz"
    },
    {
        "name": "hono",
        "version": "4.11.4",
        "sri": "sha512-U7tt8JsyrxSRKspfhtLET79pU8K+tInj5QZXs1jSugO1Vq5dFj3kmZsRldo29mTBfcjDRVRXrEZ6LS63Cog9ZA==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/hono-4.11.4.tgz"
    },
    {
        "name": "express",
        "version": "5.2.1",
        "sri": "sha512-hIS4idWWai69NezIdRt2xFVofaF4j+6INOpJlVOLDO8zXGpUVEVzIYk12UUi2JzjEzWL3IOAxcTubgz9Po0yXw==",
        "dependencies": {
            "accepts": "^2.0.0",
            "body-parser": "^2.2.1",
            "content-disposition": "^1.0.0",
            "content-type": "^1.0.5",
            "cookie": "^0.7.1",
            "cookie-signature": "^1.2.1",
            "debug": "^4.4.0",
            "depd": "^2.0.0",
            "encodeurl": "^2.0.0",
            "escape-html": "^1.0.3",
            "etag": "^1.8.1",
            "finalhandler": "^2.1.0",
            "fresh": "^2.0.0",
            "http-errors": "^2.0.0",
            "merge-descriptors": "^2.0.0",
            "mime-types": "^3.0.0",
            "on-finished": "^2.4.1",
            "once": "^1.4.0",
            "parseurl": "^1.3.3",
            "proxy-addr": "^2.0.7",
            "qs": "^6.14.0",
            "range-parser": "^1.2.1",
            "router": "^2.2.0",
            "send": "^1.1.0",
            "serve-static": "^2.2.0",
            "statuses": "^2.0.1",
            "type-is": "^2.0.1",
            "vary": "^1.1.2"
        },
        "archive": "work/plugin-dev/vendor23/express-5.2.1.tgz"
    },
    {
        "name": "raw-body",
        "version": "3.0.0",
        "sri": "sha512-RmkhL8CAyCRPXCE28MMH0z2PNWQBNk2Q09ZdxM9IOOXwxwZbN+qbWaatPkdkWIKL2ZVDImrN/pK5HTRz2PcS4g==",
        "dependencies": {
            "bytes": "3.1.2",
            "http-errors": "2.0.0",
            "iconv-lite": "0.6.3",
            "unpipe": "1.0.0"
        },
        "archive": "work/plugin-dev/vendor23/raw-body-3.0.0.tgz"
    },
    {
        "name": "ajv-formats",
        "version": "3.0.1",
        "sri": "sha512-8iUql50EUR+uUcdRQ3HDqa6EVyo3docL8g5WJ3FNcWmu62IbkGUue/pEyLBW8VGKKucTPgqeks4fIU1DA4yowQ==",
        "dependencies": {
            "ajv": "^8.0.0"
        },
        "archive": "work/plugin-dev/vendor23/ajv-formats-3.0.1.tgz"
    },
    {
        "name": "content-type",
        "version": "1.0.5",
        "sri": "sha512-nTjqfcBFEipKdXCv4YDQWCfmcLZKm81ldF0pAopTvyrFGVbcR6P/VAAd5G7N+0tTr8QqiU0tFadD6FK4NtJwOA==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/content-type-1.0.5.tgz"
    },
    {
        "name": "@hono/node-server",
        "version": "2.0.5",
        "sri": "sha512-yQFvDmyDo3y6rEOJZDUYPJ49DIKTPpIk4kGvm40xx4Ejne0Pu9a1+exxPN+C1UppWK/WGZX9F++/Xs231tE86g==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/@hono__node-server-2.0.5.tgz"
    },
    {
        "name": "json-schema-typed",
        "version": "8.0.2",
        "sri": "sha512-fQhoXdcvc3V28x7C7BMs4P5+kNlgUURe2jmUT1T//oBRMDrqy1QPelJimwZGo7Hg9VPV3EQV5Bnq4hbFy2vetA==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/json-schema-typed-8.0.2.tgz"
    },
    {
        "name": "express-rate-limit",
        "version": "8.2.1",
        "sri": "sha512-PCZEIEIxqwhzw4KF0n7QF4QqruVTcF73O5kFKUnGOyjbCCgizBBiFaYpd/fnBLUMPw/BWw9OsiN7GgrNYr7j6g==",
        "dependencies": {
            "ip-address": "10.0.1"
        },
        "archive": "work/plugin-dev/vendor23/express-rate-limit-8.2.1.tgz"
    },
    {
        "name": "zod-to-json-schema",
        "version": "3.25.1",
        "sri": "sha512-pM/SU9d3YAggzi6MtR4h7ruuQlqKtad8e9S0fmxcMi+ueAK5Korys/aWcV9LIIHTVbj01NdzxcnXSN+O74ZIVA==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/zod-to-json-schema-3.25.1.tgz"
    },
    {
        "name": "fast-uri",
        "version": "3.1.8",
        "sri": "sha512-GZMtZUTNRpOVIECoXwLNZS5xUGE+mVNbTB8h/7Rwh2TFWcBQiPzTgyZi05BF9UMZKkLJv8XBRJTlU7zg8+ZfMg==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/fast-uri-3.1.8.tgz"
    },
    {
        "name": "fast-deep-equal",
        "version": "3.1.3",
        "sri": "sha512-f3qQ9oQy9j2AhBe/H9VC91wLmKBCCU/gDOnKNAYG5hswO7BLKj09Hc5HYNz9cGI++xlpDCIgDaitVs03ATR84Q==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/fast-deep-equal-3.1.3.tgz"
    },
    {
        "name": "require-from-string",
        "version": "2.0.2",
        "sri": "sha512-Xf0nWe6RseziFMu+Ap9biiUbmplq6S9/p+7w7YXP/JBHhrUDDUhwa+vANyubuqfZWTveU//DYVGsDG7RKL/vEw==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/require-from-string-2.0.2.tgz"
    },
    {
        "name": "json-schema-traverse",
        "version": "1.0.0",
        "sri": "sha512-NM8/P9n3XjXhIZn1lLhkFaACTOURQXjWhV4BA/RnOv8xvgqtqpAX9IO4mRQxSx1Rlo4tqzeqb0sOlruaOy3dug==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/json-schema-traverse-1.0.0.tgz"
    },
    {
        "name": "vary",
        "version": "1.1.2",
        "sri": "sha512-BNGbWLfd0eUPabhkXUVm0j8uuvREyTh5ovRa/dyow/BqAbZJyC+5fU+IzQOzmAKzYqYRAISoRhdQr3eIZ/PXqg==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/vary-1.1.2.tgz"
    },
    {
        "name": "object-assign",
        "version": "4.0.0",
        "sri": "sha512-Iejvk7ZL9eGjp6QU+Ep0deFdLnCJUKeMitmape/YRAYFNK3vI48uF3ckyWLbmHom4V7MOgPTH9lhubQYiC9D6w==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/object-assign-4.0.0.tgz"
    },
    {
        "name": "qs",
        "version": "6.14.1",
        "sri": "sha512-4EK3+xJl8Ts67nLYNwqw/dsFVnCf+qR7RgXSK9jEEm9unao3njwMDdmsdvoKBKHzxd7tCYz5e5M+SnMjdtXGQQ==",
        "dependencies": {
            "side-channel": "^1.1.0"
        },
        "archive": "work/plugin-dev/vendor23/qs-6.14.1.tgz"
    },
    {
        "name": "depd",
        "version": "2.0.0",
        "sri": "sha512-g7nH6P6dyDioJogAAGprGpCtVImJhpPk/roCzdb3fIh61/s/nPsfR6onyMwkCAR/OlC3yBC0lESvUoQEAssIrw==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/depd-2.0.0.tgz"
    },
    {
        "name": "etag",
        "version": "1.8.1",
        "sri": "sha512-aIL5Fx7mawVa300al2BnEE4iNvo1qETxLrPI/o05L7z6go7fCw1J6EQmbK4FmJ2AS7kgVF/KEZWufBfdClMcPg==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/etag-1.8.1.tgz"
    },
    {
        "name": "once",
        "version": "1.4.0",
        "sri": "sha512-lNaJgI+2Q5URQBkccEKHTQOPaXdUxnZZElQTZY0MFUAuaEqe1E+Nyvgdz/aIyNi6Z9MzO5dv1H8n58/GELp3+w==",
        "dependencies": {
            "wrappy": "1"
        },
        "archive": "work/plugin-dev/vendor23/once-1.4.0.tgz"
    },
    {
        "name": "send",
        "version": "1.2.1",
        "sri": "sha512-1gnZf7DFcoIcajTjTwjwuDjzuz4PPcY2StKPlsGAQ1+YH20IRVrBaXSWmdjowTJ6u8Rc01PoYOGHXfP1mYcZNQ==",
        "dependencies": {
            "debug": "^4.4.3",
            "encodeurl": "^2.0.0",
            "escape-html": "^1.0.3",
            "etag": "^1.8.1",
            "fresh": "^2.0.0",
            "http-errors": "^2.0.1",
            "mime-types": "^3.0.2",
            "ms": "^2.1.3",
            "on-finished": "^2.4.1",
            "range-parser": "^1.2.1",
            "statuses": "^2.0.2"
        },
        "archive": "work/plugin-dev/vendor23/send-1.2.1.tgz"
    },
    {
        "name": "debug",
        "version": "4.4.3",
        "sri": "sha512-RGwwWnwQvkVfavKVt22FGLw+xYSdzARwm0ru6DhTVA3umU5hZc28V3kO4stgYryrTlLpuvgI9GiijltAjNbcqA==",
        "dependencies": {
            "ms": "^2.1.3"
        },
        "archive": "work/plugin-dev/vendor23/debug-4.4.3.tgz"
    },
    {
        "name": "fresh",
        "version": "2.0.0",
        "sri": "sha512-Rx/WycZ60HOaqLKAi6cHRKKI7zxWbJ31MhntmtwMoaTeF7XFH9hhBp8vITaMidfljRQ6eYWCKkaTK+ykVJHP2A==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/fresh-2.0.0.tgz"
    },
    {
        "name": "cookie",
        "version": "0.7.1",
        "sri": "sha512-6DnInpx7SJ2AK3+CTUE/ZM0vWTUboZCegxhC2xiIydHR9jNuTAASBrfEpHhiGOZw/nX51bHt6YQl8jsGo4y/0w==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/cookie-0.7.1.tgz"
    },
    {
        "name": "router",
        "version": "2.2.0",
        "sri": "sha512-nLTrUKm2UyiL7rlhapu/Zl45FwNgkZGaCpZbIHajDYgwlJCOzLSk+cIPAnsEqV955GjILJnKbdQC1nVPz+gAYQ==",
        "dependencies": {
            "debug": "^4.4.0",
            "depd": "^2.0.0",
            "is-promise": "^4.0.0",
            "parseurl": "^1.3.3",
            "path-to-regexp": "^8.0.0"
        },
        "archive": "work/plugin-dev/vendor23/router-2.2.0.tgz"
    },
    {
        "name": "accepts",
        "version": "2.0.0",
        "sri": "sha512-5cvg6CtKwfgdmVqY1WIiXKc3Q1bkRqGLi+2W/6ao+6Y7gu/RCwRuAhGEzh5B4KlszSuTLgZYuqFqo5bImjNKng==",
        "dependencies": {
            "mime-types": "^3.0.0",
            "negotiator": "^1.0.0"
        },
        "archive": "work/plugin-dev/vendor23/accepts-2.0.0.tgz"
    },
    {
        "name": "type-is",
        "version": "2.0.1",
        "sri": "sha512-OZs6gsjF4vMp32qrCbiVSkrFmXtG/AZhY3t0iAMrMBiAZyV9oALtXO8hsrHbMXF9x6L3grlFuwW2oAz7cav+Gw==",
        "dependencies": {
            "content-type": "^1.0.5",
            "media-typer": "^1.1.0",
            "mime-types": "^3.0.0"
        },
        "archive": "work/plugin-dev/vendor23/type-is-2.0.1.tgz"
    },
    {
        "name": "parseurl",
        "version": "1.3.3",
        "sri": "sha512-CiyeOxFT/JZyN5m0z9PfXw4SCBJ6Sygz1Dpl0wqjlhDEGGBP1GnsUVEL0p63hoG1fcj3fHynXi9NYO4nWOL+qQ==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/parseurl-1.3.3.tgz"
    },
    {
        "name": "statuses",
        "version": "2.0.2",
        "sri": "sha512-DvEy55V3DB7uknRo+4iOGT5fP1slR8wQohVdknigZPMpMstaKJQWhwiYBACJE3Ul2pTnATihhBYnRhZQHGBiRw==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/statuses-2.0.2.tgz"
    },
    {
        "name": "encodeurl",
        "version": "2.0.3",
        "sri": "sha512-mIteYONiEfc4xWf2F1WXovh1c8npzS00vNeiUPdwFF+QlVJni+gNvpQltLMQhob8rew/bWWc/bGTuUr0EUGt0w==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/encodeurl-2.0.3.tgz"
    },
    {
        "name": "mime-types",
        "version": "3.0.2",
        "sri": "sha512-Lbgzdk0h4juoQ9fCKXW4by0UJqj+nOOrI9MJ1sSj4nI8aI2eo1qmvQEie4VD1glsS250n15LsWsYtCugiStS5A==",
        "dependencies": {
            "mime-db": "^1.54.0"
        },
        "archive": "work/plugin-dev/vendor23/mime-types-3.0.2.tgz"
    },
    {
        "name": "proxy-addr",
        "version": "2.0.7",
        "sri": "sha512-llQsMLSUDUPT44jdrU/O37qlnifitDP+ZwrmmZcoSKyLKvtZxpyV0n2/bD/N4tBAAZ/gJEdZU7KMraoK1+XYAg==",
        "dependencies": {
            "forwarded": "0.2.0",
            "ipaddr.js": "1.9.1"
        },
        "archive": "work/plugin-dev/vendor23/proxy-addr-2.0.7.tgz"
    },
    {
        "name": "body-parser",
        "version": "2.2.1",
        "sri": "sha512-nfDwkulwiZYQIGwxdy0RUmowMhKcFVcYXUU7m4QlKYim1rUtg83xm2yjZ40QjDuc291AJjjeSc9b++AWHSgSHw==",
        "dependencies": {
            "bytes": "^3.1.2",
            "content-type": "^1.0.5",
            "debug": "^4.4.3",
            "http-errors": "^2.0.0",
            "iconv-lite": "^0.7.0",
            "on-finished": "^2.4.1",
            "qs": "^6.14.0",
            "raw-body": "^3.0.1",
            "type-is": "^2.0.1"
        },
        "archive": "work/plugin-dev/vendor23/body-parser-2.2.1.tgz"
    },
    {
        "name": "escape-html",
        "version": "1.0.3",
        "sri": "sha512-NiSupZ4OeuGwr68lGIeym/ksIZMJodUGOSCZ/FSnTxcrekbvqrgdUxlJOMpijaKZVjAJrWrGs/6Jy8OMuyj9ow==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/escape-html-1.0.3.tgz"
    },
    {
        "name": "http-errors",
        "version": "2.0.1",
        "sri": "sha512-4FbRdAX+bSdmo4AUFuS0WNiPz8NgFt+r8ThgNWmlrjQjt1Q7ZR9+zTlce2859x4KSXrwIsaeTqDoKQmtP8pLmQ==",
        "dependencies": {
            "depd": "~2.0.0",
            "inherits": "~2.0.4",
            "setprototypeof": "~1.2.0",
            "statuses": "~2.0.2",
            "toidentifier": "~1.0.1"
        },
        "archive": "work/plugin-dev/vendor23/http-errors-2.0.1.tgz"
    },
    {
        "name": "on-finished",
        "version": "2.4.2",
        "sri": "sha512-ATWUv387i+nLD49EiDoOft5scf32Vsdz3ktrQJG9bi7jRFmaXTssvyvj1EmeKVVgvesbqUtvQQvaS2TpTukAZQ==",
        "dependencies": {
            "ee-first": "1.1.1"
        },
        "archive": "work/plugin-dev/vendor23/on-finished-2.4.2.tgz"
    },
    {
        "name": "finalhandler",
        "version": "2.1.0",
        "sri": "sha512-/t88Ty3d5JWQbWYgaOGCCYfXRwV1+be02WqYYlL6h0lEiUAMPM8o8qKGO01YIkOHzka2up08wvgYD0mDiI+q3Q==",
        "dependencies": {
            "debug": "^4.4.0",
            "encodeurl": "^2.0.0",
            "escape-html": "^1.0.3",
            "on-finished": "^2.4.1",
            "parseurl": "^1.3.3",
            "statuses": "^2.0.1"
        },
        "archive": "work/plugin-dev/vendor23/finalhandler-2.1.0.tgz"
    },
    {
        "name": "range-parser",
        "version": "1.3.0",
        "sri": "sha512-hek2mFQpPuI4E1BBKrSto+BU3e3x4xuarsbiwr3+lf7p44juvFMV0XFWQAP3xUyqXA4RrXLIoaSUGbSt056ZMw==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/range-parser-1.3.0.tgz"
    },
    {
        "name": "serve-static",
        "version": "2.2.1",
        "sri": "sha512-xRXBn0pPqQTVQiC8wyQrKs2MOlX24zQ0POGaj0kultvoOCstBQM5yvOhAVSUwOMjQtTvsPWoNCHfPGwaaQJhTw==",
        "dependencies": {
            "encodeurl": "^2.0.0",
            "escape-html": "^1.0.3",
            "parseurl": "^1.3.3",
            "send": "^1.2.0"
        },
        "archive": "work/plugin-dev/vendor23/serve-static-2.2.1.tgz"
    },
    {
        "name": "cookie-signature",
        "version": "1.2.1",
        "sri": "sha512-78KWk9T26NhzXtuL26cIJ8/qNHANyJ/ZYrmEXFzUmhZdjpBv+DlWlOANRTGBt48YcyslsLrj0bMLFTmXvLRCOw==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/cookie-signature-1.2.1.tgz"
    },
    {
        "name": "merge-descriptors",
        "version": "2.0.0",
        "sri": "sha512-Snk314V5ayFLhp3fkUREub6WtjBfPdCPY1Ln8/8munuLuiYhsABgBVWsozAG+MWMbVEvcdcpbi9R7ww22l9Q3g==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/merge-descriptors-2.0.0.tgz"
    },
    {
        "name": "content-disposition",
        "version": "1.0.0",
        "sri": "sha512-Au9nRL8VNUut/XSzbQA38+M78dzP4D+eqg3gfJHMIHHYa3bg067xj1KxMUWj+VULbiZMowKngFFbKczUrNJ1mg==",
        "dependencies": {
            "safe-buffer": "5.2.1"
        },
        "archive": "work/plugin-dev/vendor23/content-disposition-1.0.0.tgz"
    },
    {
        "name": "bytes",
        "version": "3.1.2",
        "sri": "sha512-/Nf7TyzTx6S3yRJObOAV7956r8cr2+Oj8AC5dt8wSP3BQAoeX58NoHyCU8P8zGkNXStjTSi6fzO6F0pBdcYbEg==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/bytes-3.1.2.tgz"
    },
    {
        "name": "unpipe",
        "version": "1.0.0",
        "sri": "sha512-pjy2bYhSsufwWlKwPc+l3cN7+wuJlK6uz0YdJEOlQDbl6jo/YlPi4mb8agUkVC8BF7V8NuzeyPNqRksA3hztKQ==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/unpipe-1.0.0.tgz"
    },
    {
        "name": "iconv-lite",
        "version": "0.6.3",
        "sri": "sha512-4fCk79wshMdzMp2rH06qWrJE4iolqLhCUH+OiuIgU++RB0+94NlDL81atO7GX55uUKueo0txHNtvEyI6D7WdMw==",
        "dependencies": {
            "safer-buffer": ">= 2.1.2 < 3.0.0"
        },
        "archive": "work/plugin-dev/vendor23/iconv-lite-0.6.3.tgz"
    },
    {
        "name": "http-errors",
        "version": "2.0.0",
        "sri": "sha512-FtwrG/euBzaEjYeRqOgly7G0qviiXoJWnvEH2Z1plBdXgbyjv34pHTSb9zoeHMyDy33+DWy5Wt9Wo+TURtOYSQ==",
        "dependencies": {
            "depd": "2.0.0",
            "inherits": "2.0.4",
            "setprototypeof": "1.2.0",
            "statuses": "2.0.1",
            "toidentifier": "1.0.1"
        },
        "archive": "work/plugin-dev/vendor23/http-errors-2.0.0.tgz"
    },
    {
        "name": "ip-address",
        "version": "10.0.1",
        "sri": "sha512-NWv9YLW4PoW2B7xtzaS3NCot75m6nK7Icdv0o3lfMceJVRfSoQwqD4wEH5rLwoKJwUiZ/rfpiVBhnaF0FK4HoA==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/ip-address-10.0.1.tgz"
    },
    {
        "name": "side-channel",
        "version": "1.1.0",
        "sri": "sha512-ZX99e6tRweoUXqR+VBrslhda51Nh5MTQwou5tnUDgbtyM0dBgmhEDtWGP/xbKn6hqfPRHujUNwz5fy/wbbhnpw==",
        "dependencies": {
            "es-errors": "^1.3.0",
            "object-inspect": "^1.13.3",
            "side-channel-list": "^1.0.0",
            "side-channel-map": "^1.0.1",
            "side-channel-weakmap": "^1.0.2"
        },
        "archive": "work/plugin-dev/vendor23/side-channel-1.1.0.tgz"
    },
    {
        "name": "wrappy",
        "version": "1.0.0",
        "sri": "sha512-3y8PlpIQuv3/g9rN12ffm6FrWo+fCLlt8mtAruKSVgnPgdV4SoxOF8qmJ+6BXjsfDFe/EMUGFWjCu2dImNHjBQ==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/wrappy-1.0.0.tgz"
    },
    {
        "name": "ms",
        "version": "2.1.3",
        "sri": "sha512-6FlzubTLZG3J2a/NVCAleEhjzq5oxgHyaCU9yYXvcLsvoVaHJq/s5xXI6/XXP6tz7R9xAOtHnSO/tXtF3WRTlA==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/ms-2.1.3.tgz"
    },
    {
        "name": "is-promise",
        "version": "4.0.0",
        "sri": "sha512-hvpoI6korhJMnej285dSg6nu1+e6uxs7zG3BYAm5byqDsgJNWwxzM6z6iZiAgQR4TJ30JmBTOwqZUw3WlyH3AQ==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/is-promise-4.0.0.tgz"
    },
    {
        "name": "path-to-regexp",
        "version": "8.0.0",
        "sri": "sha512-GAWaqWlTjYK/7SVpIUA6CTxmcg65SP30sbjdCvyYReosRkk7Z/LyHWwkK3Vu0FcIi0FNTADUs4eh1AsU5s10cg==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/path-to-regexp-8.0.0.tgz"
    },
    {
        "name": "negotiator",
        "version": "1.1.0",
        "sri": "sha512-NMPBRMJgiQHjbd8phG3Vebdx4kZ1H121rbl5IkMqeOsahptB9BKo/d7oJ3zTXqTgagn2bWlNSXkh0QUGM31RYg==",
        "dependencies": {
            "content-type": "^2.1.0"
        },
        "archive": "work/plugin-dev/vendor23/negotiator-1.1.0.tgz"
    },
    {
        "name": "media-typer",
        "version": "1.1.0",
        "sri": "sha512-aisnrDP4GNe06UcKFnV5bfMNPBUw4jsLGaWwWfnH3v02GnBuXX2MCVn5RbrWo0j3pczUilYblq7fQ7Nw2t5XKw==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/media-typer-1.1.0.tgz"
    },
    {
        "name": "mime-db",
        "version": "1.54.0",
        "sri": "sha512-aU5EJuIN2WDemCcAp2vFBfp/m4EAhWJnUNSSw0ixs7/kXbd6Pg64EmwJkNdFhB8aWt1sH2CTXrLxo/iAGV3oPQ==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/mime-db-1.54.0.tgz"
    },
    {
        "name": "forwarded",
        "version": "0.2.0",
        "sri": "sha512-buRG0fpBtRHSTCOASe6hD258tEubFoRLb4ZNA6NxMVHNw2gOcwHo9wyablzMzOA5z9xA9L1KNjk/Nt6MT9aYow==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/forwarded-0.2.0.tgz"
    },
    {
        "name": "ipaddr.js",
        "version": "1.9.1",
        "sri": "sha512-0KI/607xoxSToH7GjN1FfSbLoU0+btTicjsQSWQlh/hZykN8KpmMf7uYwPW3R+akZ6R/w18ZlXSHBYXiYUPO3g==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/ipaddr.js-1.9.1.tgz"
    },
    {
        "name": "raw-body",
        "version": "3.0.1",
        "sri": "sha512-9G8cA+tuMS75+6G/TzW8OtLzmBDMo8p1JRxN5AZ+LAp8uxGA8V8GZm4GQ4/N5QNQEnLmg6SS7wyuSmbKepiKqA==",
        "dependencies": {
            "bytes": "3.1.2",
            "http-errors": "2.0.0",
            "iconv-lite": "0.7.0",
            "unpipe": "1.0.0"
        },
        "archive": "work/plugin-dev/vendor23/raw-body-3.0.1.tgz"
    },
    {
        "name": "iconv-lite",
        "version": "0.7.0",
        "sri": "sha512-cf6L2Ds3h57VVmkZe+Pn+5APsT7FpqJtEhhieDCvrE2MK5Qk9MyffgQyuxQTm6BChfeZNtcOLHp9IcWRVcIcBQ==",
        "dependencies": {
            "safer-buffer": ">= 2.1.2 < 3.0.0"
        },
        "archive": "work/plugin-dev/vendor23/iconv-lite-0.7.0.tgz"
    },
    {
        "name": "inherits",
        "version": "2.0.4",
        "sri": "sha512-k/vGaX4/Yla3WzyMCvTQOXYeIHvqOKtnqBduzTHpzpQZzAskKMhZ2K+EnBiSM9zGSoIFeMpXKxa4dYeZIQqewQ==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/inherits-2.0.4.tgz"
    },
    {
        "name": "toidentifier",
        "version": "1.0.1",
        "sri": "sha512-o5sSPKEkg/DIQNmH43V0/uerLrpzVedkUh8tGNvaeXpfpuwjKenlSox/2O/BTlZUtEe+JG7s5YhEz608PlAHRA==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/toidentifier-1.0.1.tgz"
    },
    {
        "name": "setprototypeof",
        "version": "1.2.0",
        "sri": "sha512-E5LDX7Wrp85Kil5bhZv46j8jOeboKq5JMmYM3gVGdGH8xFpPWXUMsNrlODCrkoxMEeNi/XZIwuRvY4XNwYMJpw==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/setprototypeof-1.2.0.tgz"
    },
    {
        "name": "ee-first",
        "version": "1.1.1",
        "sri": "sha512-WMwm9LhRUo+WUaRN+vRuETqG89IgZphVSNkdFgeb6sS/E4OrDIN7t48CAewSHXc6C8lefD8KKfr5vY61brQlow==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/ee-first-1.1.1.tgz"
    },
    {
        "name": "safe-buffer",
        "version": "5.2.1",
        "sri": "sha512-rp3So07KcdmmKbGvgaNxQSJr7bGVSVk5S9Eq1F+ppbRo70+YeaDxkw5Dd8NPN+GD6bjnYm2VuPuCXmpuYvmCXQ==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/safe-buffer-5.2.1.tgz"
    },
    {
        "name": "safer-buffer",
        "version": "2.1.2",
        "sri": "sha512-YZo3K82SD7Riyi0E1EQPojLz7kpepnSQI9IyPbHHg1XXXevb5dJI7tpyN2ADxGcQbHG7vcyRHk0cbwqcQriUtg==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/safer-buffer-2.1.2.tgz"
    },
    {
        "name": "statuses",
        "version": "2.0.1",
        "sri": "sha512-RwNA9Z/7PrK06rYLIzFMlaF+l73iwpzsqRIFgbMLbTcLD6cOao82TaWefPXQvB2fOC4AjuYSEndS7N/mTCbkdQ==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/statuses-2.0.1.tgz"
    },
    {
        "name": "es-errors",
        "version": "1.3.0",
        "sri": "sha512-Zf5H2Kxt2xjTvbJvP2ZWLEICxA6j+hAmMzIlypy4xcBg1vKVnx89Wy0GbS+kf5cwCVFFzdCFh2XSCFNULS6csw==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/es-errors-1.3.0.tgz"
    },
    {
        "name": "object-inspect",
        "version": "1.13.3",
        "sri": "sha512-kDCGIbxkDSXE3euJZZXzc6to7fCrKHNI/hSRQnRuQ+BWjFNzZwiFF8fj/6o2t2G9/jTj8PSIYTfCLelLZEeRpA==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/object-inspect-1.13.3.tgz"
    },
    {
        "name": "side-channel-map",
        "version": "1.0.1",
        "sri": "sha512-VCjCNfgMsby3tTdo02nbjtM/ewra6jPHmpThenkTYh8pG9ucZ/1P8So4u4FGBek/BjpOVsDCMoLA/iuBKIFXRA==",
        "dependencies": {
            "call-bound": "^1.0.2",
            "es-errors": "^1.3.0",
            "get-intrinsic": "^1.2.5",
            "object-inspect": "^1.13.3"
        },
        "archive": "work/plugin-dev/vendor23/side-channel-map-1.0.1.tgz"
    },
    {
        "name": "side-channel-list",
        "version": "1.0.0",
        "sri": "sha512-FCLHtRD/gnpCiCHEiJLOwdmFP+wzCmDEkc9y7NsYxeF4u7Btsn1ZuwgwJGxImImHicJArLP4R0yX4c2KCrMrTA==",
        "dependencies": {
            "es-errors": "^1.3.0",
            "object-inspect": "^1.13.3"
        },
        "archive": "work/plugin-dev/vendor23/side-channel-list-1.0.0.tgz"
    },
    {
        "name": "side-channel-weakmap",
        "version": "1.0.2",
        "sri": "sha512-WPS/HvHQTYnHisLo9McqBHOJk2FkHO/tlpvldyrnem4aeQp4hai3gythswg6p01oSoTl58rcpiFAjF2br2Ak2A==",
        "dependencies": {
            "call-bound": "^1.0.2",
            "es-errors": "^1.3.0",
            "get-intrinsic": "^1.2.5",
            "object-inspect": "^1.13.3",
            "side-channel-map": "^1.0.1"
        },
        "archive": "work/plugin-dev/vendor23/side-channel-weakmap-1.0.2.tgz"
    },
    {
        "name": "content-type",
        "version": "2.1.0",
        "sri": "sha512-mj7UPXE0jaqaOsukNZRUEfEi2AcL7C/vwmwcHV0O97eO1E1pxBZuyjlZrx5seTaNBg1U6+o35wpa35Qfcc+7ag==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/content-type-2.1.0.tgz"
    },
    {
        "name": "call-bound",
        "version": "1.0.2",
        "sri": "sha512-0lk0PHFe/uz0vl527fG9CgdE9WdafjDbCXvBbs+LUv000TVt2Jjhqbs4Jwm8gz070w8xXyEAxrPOMullsxXeGg==",
        "dependencies": {
            "call-bind": "^1.0.8",
            "get-intrinsic": "^1.2.5"
        },
        "archive": "work/plugin-dev/vendor23/call-bound-1.0.2.tgz"
    },
    {
        "name": "get-intrinsic",
        "version": "1.2.5",
        "sri": "sha512-Y4+pKa7XeRUPWFNvOOYHkRYrfzW07oraURSvjDmRVOJ748OrVmeXtpE4+GCEHncjCjkTxPNRt8kEbxDhsn6VTg==",
        "dependencies": {
            "call-bind-apply-helpers": "^1.0.0",
            "dunder-proto": "^1.0.0",
            "es-define-property": "^1.0.1",
            "es-errors": "^1.3.0",
            "function-bind": "^1.1.2",
            "gopd": "^1.2.0",
            "has-symbols": "^1.1.0",
            "hasown": "^2.0.2"
        },
        "archive": "work/plugin-dev/vendor23/get-intrinsic-1.2.5.tgz"
    },
    {
        "name": "call-bind",
        "version": "1.0.8",
        "sri": "sha512-oKlSFMcMwpUg2ednkhQ454wfWiU/ul3CkJe/PEHcTKuiX6RpbehUiFMXu13HalGZxfUwCQzZG747YXBn1im9ww==",
        "dependencies": {
            "call-bind-apply-helpers": "^1.0.0",
            "es-define-property": "^1.0.0",
            "get-intrinsic": "^1.2.4",
            "set-function-length": "^1.2.2"
        },
        "archive": "work/plugin-dev/vendor23/call-bind-1.0.8.tgz"
    },
    {
        "name": "gopd",
        "version": "1.2.0",
        "sri": "sha512-ZUKRh6/kUFoAiTAtTYPZJ3hw9wNxx+BIBOijnlG9PnrJsCcSjs1wyyD6vJpaYtgnzDrKYRSqf3OO6Rfa93xsRg==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/gopd-1.2.0.tgz"
    },
    {
        "name": "hasown",
        "version": "2.0.2",
        "sri": "sha512-0hJU9SCPvmMzIBdZFqNPXWa6dqh7WdH0cII9y+CyS8rG3nL48Bclra9HmKhVVUHyPWNH5Y7xDwAB7bfgSjkUMQ==",
        "dependencies": {
            "function-bind": "^1.1.2"
        },
        "archive": "work/plugin-dev/vendor23/hasown-2.0.2.tgz"
    },
    {
        "name": "has-symbols",
        "version": "1.1.0",
        "sri": "sha512-1cDNdwJ2Jaohmb3sg4OmKaMBwuC48sYni5HUw2DvsC8LjGTLK9h+eb1X6RyuOHe4hT0ULCW68iomhjUoKUqlPQ==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/has-symbols-1.1.0.tgz"
    },
    {
        "name": "dunder-proto",
        "version": "1.0.0",
        "sri": "sha512-9+Sj30DIu+4KvHqMfLUGLFYL2PkURSYMVXJyXe92nFRvlYq5hBjLEhblKB+vkd/WVlUYMWigiY07T91Fkk0+4A==",
        "dependencies": {
            "call-bind-apply-helpers": "^1.0.0",
            "es-errors": "^1.3.0",
            "gopd": "^1.2.0"
        },
        "archive": "work/plugin-dev/vendor23/dunder-proto-1.0.0.tgz"
    },
    {
        "name": "function-bind",
        "version": "1.1.2",
        "sri": "sha512-7XHNxH7qX9xG5mIwxkhumTox/MIRNcOgDrxWsMt2pAr23WHp6MrRlN7FBSFpCpr+oVO0F744iUgR82nJMfG2SA==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/function-bind-1.1.2.tgz"
    },
    {
        "name": "es-define-property",
        "version": "1.0.1",
        "sri": "sha512-e3nRfgfUZ4rNGL232gUgX06QNyyez04KdjFrF+LTRoOXmrOgFKDg4BCdsjW8EnT69eqdYGmRpJwiPVYNrCaW3g==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/es-define-property-1.0.1.tgz"
    },
    {
        "name": "call-bind-apply-helpers",
        "version": "1.0.0",
        "sri": "sha512-CCKAP2tkPau7D3GE8+V8R6sQubA9R5foIzGp+85EXCVSCivuxBNAWqcpn72PKYiIcqoViv/kcUDpaEIMBVi1lQ==",
        "dependencies": {
            "es-errors": "^1.3.0",
            "function-bind": "^1.1.2"
        },
        "archive": "work/plugin-dev/vendor23/call-bind-apply-helpers-1.0.0.tgz"
    },
    {
        "name": "set-function-length",
        "version": "1.2.2",
        "sri": "sha512-pgRc4hJ4/sNjWCSS9AmnS40x3bNMDTknHgL5UaMBTMyJnU90EgWh1Rz+MC9eFu4BuN/UwZjKQuY/1v3rM7HMfg==",
        "dependencies": {
            "define-data-property": "^1.1.4",
            "es-errors": "^1.3.0",
            "function-bind": "^1.1.2",
            "get-intrinsic": "^1.2.4",
            "gopd": "^1.0.1",
            "has-property-descriptors": "^1.0.2"
        },
        "archive": "work/plugin-dev/vendor23/set-function-length-1.2.2.tgz"
    },
    {
        "name": "define-data-property",
        "version": "1.1.4",
        "sri": "sha512-rBMvIzlpA8v6E+SJZoo++HAYqsLrkg7MSfIinMPFhmkorw7X+dOXVJQs+QT69zGkzMyfDnIMN2Wid1+NbL3T+A==",
        "dependencies": {
            "es-define-property": "^1.0.0",
            "es-errors": "^1.3.0",
            "gopd": "^1.0.1"
        },
        "archive": "work/plugin-dev/vendor23/define-data-property-1.1.4.tgz"
    },
    {
        "name": "has-property-descriptors",
        "version": "1.0.2",
        "sri": "sha512-55JNKuIW+vq4Ke1BjOTjM2YctQIvCT7GFzHwmfZPGo5wnrgkid0YQtnAleFSqumZm4az3n2BS+erby5ipJdgrg==",
        "dependencies": {
            "es-define-property": "^1.0.0"
        },
        "archive": "work/plugin-dev/vendor23/has-property-descriptors-1.0.2.tgz"
    },
    {
        "name": "mysql2",
        "version": "3.24.6",
        "sri": "sha512-enu73KhbAua2L3dIxjc6qg6ZJ7H3pt1BImZASWNWY5xSsmJ1ZuUPULTDGXgmJbI61vb+nJAG19IZclIq19UidQ==",
        "dependencies": {
            "long": "^5.3.2",
            "lru.min": "^1.1.4",
            "iconv-lite": "^0.7.3",
            "sql-escaper": "^1.5.1",
            "aws-ssl-profiles": "^1.1.2",
            "generate-function": "^2.3.1",
            "named-placeholders": "^1.1.6"
        },
        "archive": "work/plugin-dev/vendor23/mysql2-3.24.6.tgz"
    },
    {
        "name": "aws-ssl-profiles",
        "version": "1.1.2",
        "sri": "sha512-NZKeq9AfyQvEeNlN0zSYAaWrmBffJh3IELMZfRpJVWgrpEbtEpnjvzqBPf+mxoI287JohRDoa+/nsfqqiZmF6g==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/aws-ssl-profiles-1.1.2.tgz"
    },
    {
        "name": "generate-function",
        "version": "2.3.1",
        "sri": "sha512-eeB5GfMNeevm/GRYq20ShmsaGcmI81kIX2K9XQx5miC8KdHaC6Jm0qQ8ZNeGOi7wYB8OsdxKs+Y2oVuTFuVwKQ==",
        "dependencies": {
            "is-property": "^1.0.2"
        },
        "archive": "work/plugin-dev/vendor23/generate-function-2.3.1.tgz"
    },
    {
        "name": "is-property",
        "version": "1.0.2",
        "sri": "sha512-Ks/IoX00TtClbGQr4TWXemAnktAQvYB7HzcCxDGqEZU6oCmb2INHuOoKxbtR+HFkmYWBKv/dOZtGRiAjDhj92g==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/is-property-1.0.2.tgz"
    },
    {
        "name": "iconv-lite",
        "version": "0.7.3",
        "sri": "sha512-IKXpvIzjnC9XTAUbVBcMfGS0EPaIXtW6v+zr+RRp+hqULEpo0owZax6wyRwPOJbWbzjYspQwusTsfVr0ifh4uQ==",
        "dependencies": {
            "safer-buffer": ">= 2.1.2 < 3.0.0"
        },
        "archive": "work/plugin-dev/vendor23/iconv-lite-0.7.3.tgz"
    },
    {
        "name": "long",
        "version": "5.3.2",
        "sri": "sha512-mNAgZ1GmyNhD7AuqnTG3/VQ26o760+ZYBPKjPvugO8+nLbYfX6TVpJPseBvopbdY+qpZ/lKUnmEc1LeZYS3QAA==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/long-5.3.2.tgz"
    },
    {
        "name": "lru.min",
        "version": "1.1.4",
        "sri": "sha512-DqC6n3QQ77zdFpCMASA1a3Jlb64Hv2N2DciFGkO/4L9+q/IpIAuRlKOvCXabtRW6cQf8usbmM6BE/TOPysCdIA==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/lru.min-1.1.4.tgz"
    },
    {
        "name": "named-placeholders",
        "version": "1.1.6",
        "sri": "sha512-Tz09sEL2EEuv5fFowm419c1+a/jSMiBjI9gHxVLrVdbUkkNUUfjsVYs9pVZu5oCon/kmRh9TfLEObFtkVxmY0w==",
        "dependencies": {
            "lru.min": "^1.1.0"
        },
        "archive": "work/plugin-dev/vendor23/named-placeholders-1.1.6.tgz"
    },
    {
        "name": "sql-escaper",
        "version": "1.5.1",
        "sri": "sha512-4toX5E1fQbBrpfXidaHnF0669nkAdETeIPTs2SUjxxD7RRIs9ICG4gtpmfc68JCEKehsdwLFqBu9VlQqZ1P1gg==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/sql-escaper-1.5.1.tgz"
    },
    {
        "name": "postgres",
        "version": "4.2.0",
        "sri": "sha512-9/HKJPaDuY7bhg97y8aYcTaF9hNAXGu85Fo/TNGnPkVoTGZWLsJNcLmhjv291K4mxC4glRdsfsbV42986JbntQ==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/postgres-4.2.0.tgz"
    },
    {
        "name": "lucide-react",
        "version": "0.468.0",
        "sri": "sha512-6koYRhnM2N0GGZIdXzSeiNwguv1gt/FAjZOiPl76roBi3xKEXa4WmfpxgQwTTL4KipXjefrnf3oV4IsYhi4JFA==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/lucide-react-0.468.0.tgz"
    },
    {
        "name": "@huggingface/tokenizers",
        "version": "0.2.0",
        "sri": "sha512-LidMHe1FpcSYH4vcSjXooda34pC0M8m1gmDOv7SQi6Iv+ib1zX7J3sHBCC9/3FPCkn2k1b55FneVqMRxrr99pg==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/@huggingface__tokenizers-0.2.0.tgz"
    },
    {
        "name": "onnxruntime-common",
        "version": "1.31.0-dev.20260911-2a43ec07e",
        "sri": "sha512-gBuF6U32YErKIAt+yD7DeGBpjRxhJ1uJwako6ygjokSZULDU6Pd+KWComX8Tumk1hYVHRxjPj7mdMnD0ryAPOw==",
        "dependencies": {},
        "archive": "work/plugin-dev/vendor23/onnxruntime-common-1.31.0-dev.20260911-2a43ec07e.tgz"
    }
]
