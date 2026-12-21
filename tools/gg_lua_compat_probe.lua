-- Run this script in the target GameGuardian build.
-- It records both runtime results and GG-generated chunks for the compiler test oracle.

local cases = {
  { name = "idiv_positive", source = "return function(a, b) return a // b end", args = { 7, 3 } },
  { name = "idiv_negative_positive", source = "return function(a, b) return a // b end", args = { -7, 3 } },
  { name = "idiv_positive_negative", source = "return function(a, b) return a // b end", args = { 7, -3 } },
  { name = "idiv_negative_negative", source = "return function(a, b) return a // b end", args = { -7, -3 } },
  { name = "mod_positive", source = "return function(a, b) return a % b end", args = { 7, 3 } },
  { name = "mod_negative_positive", source = "return function(a, b) return a % b end", args = { -7, 3 } },
  { name = "mod_positive_negative", source = "return function(a, b) return a % b end", args = { 7, -3 } },
  { name = "mod_negative_negative", source = "return function(a, b) return a % b end", args = { -7, -3 } },
  { name = "mod_divide_by_zero", source = "return function(a, b) return a % b end", args = { 1, 0 } },
  { name = "band", source = "return function(a, b) return a & b end", args = { 6, 3 } },
  { name = "bor", source = "return function(a, b) return a | b end", args = { 4, 1 } },
  { name = "bxor", source = "return function(a, b) return a ~ b end", args = { 6, 3 } },
  { name = "bnot_zero", source = "return function(a) return ~a end", args = { 0 } },
  { name = "bnot_positive", source = "return function(a) return ~a end", args = { 7 } },
  { name = "bnot_negative", source = "return function(a) return ~a end", args = { -1 } },
  { name = "shl", source = "return function(a, b) return a << b end", args = { 1, 5 } },
  { name = "shr", source = "return function(a, b) return a >> b end", args = { 32, 2 } },
  { name = "band_reg_const", source = "return function(a) return a & 3 end", args = { 6 } },
  { name = "band_const_reg", source = "return function(a) return 3 & a end", args = { 6 } },
  { name = "band_negative", source = "return function(a, b) return a & b end", args = { -6, 3 } },
  { name = "band_integral_float", source = "return function(a, b) return a & b end", args = { 6.0, 3 } },
  { name = "band_fractional_float", source = "return function(a, b) return a & b end", args = { 6.5, 3 } },
  { name = "shl_reg_const", source = "return function(a) return a << 2 end", args = { 3 } },
  { name = "shl_const_reg", source = "return function(a) return 2 << a end", args = { 3 } },
  { name = "shr_reg_const", source = "return function(a) return a >> 2 end", args = { 32 } },
  { name = "shr_const_reg", source = "return function(a) return 32 >> a end", args = { 2 } },
  { name = "shl_zero", source = "return function(a, b) return a << b end", args = { 7, 0 } },
  { name = "shl_negative_count", source = "return function(a, b) return a << b end", args = { 8, -1 } },
  { name = "shl_large_count", source = "return function(a, b) return a << b end", args = { 1, 64 } },
  { name = "shr_zero", source = "return function(a, b) return a >> b end", args = { -7, 0 } },
  { name = "shr_negative_count", source = "return function(a, b) return a >> b end", args = { 8, -1 } },
  { name = "shr_large_count", source = "return function(a, b) return a >> b end", args = { 1, 64 } },
  { name = "shr_negative_value", source = "return function(a, b) return a >> b end", args = { -8, 2 } },
  { name = "precedence_bitwise", source = "return function() return 1 | 2 & 4 end", args = {} },
  { name = "precedence_shift", source = "return function() return 1 + 2 << 3 end", args = {} },
  { name = "precedence_xor", source = "return function() return 1 | 3 ~ 1 & 2 end", args = {} },
  { name = "div_first_integer", source = "return function(a, b) return a / b end", args = { 3, 2.0 } },
  { name = "div_first_float", source = "return function(a, b) return a / b end", args = { 3.0, 2 } },
  { name = "add_first_integer", source = "return function(a, b) return a + b end", args = { 3, 2.5 } },
  { name = "add_first_float", source = "return function(a, b) return a + b end", args = { 2.5, 3 } },
  { name = "div_by_zero", source = "return function(a, b) return a / b end", args = { 1.0, 0.0 } },
  { name = "large_integer_literal", source = "return function() return 9007199254740993 // 1 end", args = {} },
  { name = "negative_large_integer", source = "return function() return -9007199254740993 end", args = {} },
  { name = "large_integer_add", source = "return function() return 9007199254740993 + 1 end", args = {} },
  { name = "large_integer_compare", source = "return function() return 9007199254740993 == 9007199254740992 end", args = {} },
  { name = "hex_integer_literal", source = "return function() return 0x7fffffffffffffff & 255 end", args = {} },
  { name = "hex_integer_min", source = "return function() return 0x8000000000000000 end", args = {} },
  { name = "negative_hex_integer_min", source = "return function() return -0x8000000000000000 end", args = {} },
  { name = "integer_max_overflow", source = "return function() return 0x7fffffffffffffff + 1 end", args = {} },
  { name = "hex_integer_all_ones", source = "return function() return 0xffffffffffffffff end", args = {} },
  { name = "hex_integer_32_boundary", source = "return function() return 0x100000000 end", args = {} },
  { name = "hex_integer_low_word", source = "return function() return 0xffffffff end", args = {} },
  { name = "decimal_integer_min", source = "return function() return -9223372036854775808 end", args = {} },
  { name = "scientific_literal", source = "return function() return 1e20 // 3 end", args = {} },
  {
    name = "control_flow_closure",
    source = "return function(limit, delta) local total = 0; for i = 1, limit do if (i & 1) ~= 0 then total = total + (i << 1) end end; local captured = total; local function finish(extra) return (captured + extra) ~ 3 end; return finish(delta) end",
    args = { 7, 5 },
  },
}

local function toHex(binary)
  local encoded = {}
  for i = 1, #binary do
    encoded[i] = string.format("%02X", string.byte(binary, i))
  end
  return table.concat(encoded)
end

local report = {
  version = gg.VERSION,
  runId = tostring(gg.VERSION) .. "-" .. tostring({}),
  status = "running",
  stage = "startup",
  cases = {},
}

local outputPath = "/sdcard/Download/gg_lua_compat_probe_results.lua"

local function saveReport(stage)
  report.stage = stage
  report.saveError = nil
  local callOk, saved, saveError = pcall(gg.saveVariable, report, outputPath)
  if not callOk then
    report.saveError = tostring(saved)
    return false
  end
  -- GG 101.1 writes the file successfully but returns nil instead of true.
  if saved == false or type(saved) == "string" or saveError ~= nil then
    report.saveError = tostring(saveError)
    if saveError == nil then report.saveError = tostring(saved) end
    return false
  end
  if saved ~= nil and saved ~= true then
    report.saveError = tostring(saved)
    return false
  end
  return true
end

local function checkpoint(stage)
  if not saveReport(stage) then
    error("Could not save report at " .. stage .. ": " .. tostring(report.saveError), 0)
  end
end

local function invoke(fn, args)
  if #args == 0 then
    return pcall(fn)
  elseif #args == 1 then
    return pcall(fn, args[1])
  end
  return pcall(fn, args[1], args[2])
end

local function runCase(case)
  local record = { name = case.name, source = case.source }
  local loader, loadError = load(case.source, "gg_probe_" .. case.name)
  if loader then
    local ok, fnOrError = pcall(loader)
    if ok and type(fnOrError) == "function" then
      local callOk, value = invoke(fnOrError, case.args)
      record.ok = callOk
      if callOk then
        record.valueType = type(value)
        record.value = tostring(value)
      else
        record.error = tostring(value)
      end
      local dumpOk, chunkOrError = pcall(string.dump, fnOrError)
      if dumpOk then
        record.chunkHex = toHex(chunkOrError)
      else
        record.dumpError = tostring(chunkOrError)
      end
    else
      record.ok = false
      record.error = tostring(fnOrError)
    end
  else
    record.ok = false
    record.error = tostring(loadError)
  end
  report.cases[#report.cases + 1] = record
end

local function main()
  checkpoint("loaded")
  for index, case in ipairs(cases) do
    report.currentCase = case.name
    local caseCallOk, caseError = pcall(runCase, case)
    if not caseCallOk then
      report.cases[#report.cases + 1] = {
        name = case.name,
        ok = false,
        harnessError = tostring(caseError),
      }
    end
    checkpoint("case_" .. tostring(index) .. "_" .. case.name)
  end

  local succeeded = 0
  local failed = 0
  for _, record in ipairs(report.cases) do
    if record.ok then succeeded = succeeded + 1 else failed = failed + 1 end
  end
  report.summary = { total = #cases, recorded = #report.cases, succeeded = succeeded, failed = failed }
  report.currentCase = nil
  report.status = "completed"
  report.completed = true
  checkpoint("complete")
end

local mainOk, mainError = xpcall(main, function(message) return tostring(message) end)
if not mainOk then
  local failedAt = report.stage
  report.status = "fatal_error"
  report.failedAt = failedAt
  report.fatalError = tostring(mainError)
  local saved = saveReport("fatal_error")
  gg.alert("GG compatibility probe stopped\nStage " .. tostring(failedAt) .. "\n" .. tostring(mainError)
    .. (saved and "\nPartial report saved to " .. outputPath or "\nReport save failed: " .. tostring(report.saveError)))
else
  local summary = report.summary or { total = 0, succeeded = 0, failed = 0 }
  gg.alert("Probe results saved to " .. outputPath .. "\nGG version " .. tostring(report.version)
    .. "\nSucceeded " .. tostring(summary.succeeded) .. " / " .. tostring(summary.total)
    .. "\nStatus " .. tostring(report.status))
end
