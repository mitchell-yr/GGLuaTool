# GG Lua compatibility probes

These probes verify the app's Lua 5.3-style compiler output against GameGuardian.

## Reference results

The captured oracle in `gg_lua_compat_probe_results_101_1.lua` was produced by GG 101.1 on a rooted Android 10 device. It confirms the appended opcode IDs and RK operand layout shown below.

| Opcode | ID |
| --- | ---: |
| `OP_IDIV` | 40 |
| `OP_BNOT` | 41 |
| `OP_BAND` | 42 |
| `OP_BOR` | 43 |
| `OP_BXOR` | 44 |
| `OP_SHL` | 45 |
| `OP_SHR` | 46 |

The 18-case app-compiler result is recorded in `gg_lua_app_compiler_probe_results_101_1.lua`. It includes integer division, GG's operand-sensitive `/` behavior, bitwise operations, shifts, and register/constant operand order. All 18 cases loaded and matched their expected values on GG 101.1.

## Run the probes

Push `gg_lua_compat_probe.lua` to the device and run it from GG to capture GG-generated chunks and runtime behavior.

Push `gg_lua_app_compiler_probe.luac` and `gg_lua_app_compiler_probe.lua` to the device, then run the Lua runner from GG. The runner loads the app-compiler chunk and writes a results file to the Download directory.

The checked-in `.luac` is a compatibility fixture generated with the app's `LuaC.ggInstance` profile. Regenerate the app build and fixture when compiler code changes before treating the recorded GG result as validation of a newer build.
