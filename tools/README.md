# GG Lua compatibility probes

These probes verify the app's Lua 5.3-style compiler output against GameGuardian.

## Existing reference results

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

The checked-in `gg_lua_app_compiler_probe_results_101_1.lua` is the earlier 18-case baseline. It includes integer division, GG's operand-sensitive `/` behavior, bitwise operations, shifts, and register/constant operand order. All 18 baseline cases loaded and matched their recorded values on GG 101.1.

The expanded 55-case comparison completed on GG 101.1 and Android 10 on December 21, 2026. All 55 app-compiled functions loaded and matched GG's native results. The captured report is `gg_lua_app_compiler_probe_results_101_1_55.lua`. Added cases cover exact signed 64-bit decimal and hexadecimal boundaries, unary negation of the minimum signed integer, integer overflow, and large integer arithmetic and comparison.

## Run the GG-native oracle

Run `gg_lua_compat_probe.lua` from GG to capture GG-generated chunks and runtime results. The probe saves its progress after each case to `/sdcard/Download/gg_lua_compat_probe_results.lua`. GG 101.1 may return `nil` from `gg.saveVariable` even when it writes the file, so the runner accepts that return value unless the API reports an error. Its report includes a run ID, current stage, per-case result or error, final counts, and a completion marker. A report without `status = "completed"` is an interrupted run.

## Run the app-compiler comparison

Compile `gg_lua_app_compiler_probe_source.lua` with the app's GG profile. Put the resulting chunk at `/sdcard/Download/gg_lua_app_compiler_probe.luac`, then run `gg_lua_app_compiler_probe.lua` in GG. For every case, the runner compares the app-compiled function with the same source compiled natively by GG in that run. Results are saved incrementally to `/sdcard/Download/gg_lua_app_compiler_probe_results.lua`.

The comparison report records the GG version, a run ID, stage, native and app outcomes, normalized error text, per-case match status, totals, and a completion marker. Matching errors are compared after removing chunk path, line number, and source-local variable labels. Both original error strings remain in the report. A fatal or interrupted run must not be counted as a completed compatibility result.

The checked-in `.luac` is generated from the current 55-case source. The original 18-case results remain as historical evidence, and the 55-case GG 101.1 device report is preserved alongside them.
