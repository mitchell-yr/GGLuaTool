-- Loads the app-compiled chunk in GG and compares every case with GG's own
-- source compiler in the same process.
local chunkPath = "/sdcard/Download/gg_lua_app_compiler_probe.luac"
local resultPath = "/sdcard/Download/gg_lua_app_compiler_probe_results.lua"
local expectedSuite = "gg-diff-55-v1"
local report = {
  version = gg.VERSION,
  suite = expectedSuite,
  runId = tostring(gg.VERSION) .. "-" .. tostring({}),
  status = "running",
  stage = "startup",
  cases = {},
}

local function saveReport(stage)
  report.stage = stage
  report.saveError = nil
  local callOk, saved, saveError = pcall(gg.saveVariable, report, resultPath)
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

local function normalizedError(message)
  local text = tostring(message)
  -- GG includes different chunk paths, line numbers, and function labels for
  -- source-compiled and app-compiled chunks. Compare the operator/type error
  -- itself while keeping its operands and explanation intact.
  local semantic = text:match("([^\n]*attempt to perform[^\n]*)")
    or text:match("([^\n]*has no integer representation[^\n]*)")
  if semantic then
    -- GG may append the source-local name only for source-compiled chunks.
    -- The operator and value error remain identical without that label.
    return semantic:gsub(" %(local '[^']*'%)", "")
  end

  text = text:gsub("^[^\n]*\n", "", 1)
  text = text:gsub("^`[^\n]*`\n", "", 1)
  return text:gsub("^%s+", "")
end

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
  { name = "div_first_integer", source = "return function(a, b) return a / b end", args = { 3, 2.0 } },
  { name = "div_first_float", source = "return function(a, b) return a / b end", args = { 3.0, 2 } },
  { name = "div_by_zero", source = "return function(a, b) return a / b end", args = { 1.0, 0.0 } },
  { name = "add_first_integer", source = "return function(a, b) return a + b end", args = { 3, 2.5 } },
  { name = "add_first_float", source = "return function(a, b) return a + b end", args = { 2.5, 3 } },
  { name = "bnot_zero", source = "return function(a) return ~a end", args = { 0 } },
  { name = "bnot_positive", source = "return function(a) return ~a end", args = { 7 } },
  { name = "bnot_negative", source = "return function(a) return ~a end", args = { -1 } },
  { name = "band", source = "return function(a, b) return a & b end", args = { 6, 3 } },
  { name = "band_reg_const", source = "return function(a) return a & 3 end", args = { 6 } },
  { name = "band_const_reg", source = "return function(a) return 3 & a end", args = { 6 } },
  { name = "band_negative", source = "return function(a, b) return a & b end", args = { -6, 3 } },
  { name = "band_integral_float", source = "return function(a, b) return a & b end", args = { 6.0, 3 } },
  { name = "band_fractional_float", source = "return function(a, b) return a & b end", args = { 6.5, 3 } },
  { name = "bor", source = "return function(a, b) return a | b end", args = { 4, 1 } },
  { name = "bxor", source = "return function(a, b) return a ~ b end", args = { 6, 3 } },
  { name = "shl", source = "return function(a, b) return a << b end", args = { 1, 5 } },
  { name = "shl_reg_const", source = "return function(a) return a << 2 end", args = { 3 } },
  { name = "shl_const_reg", source = "return function(a) return 2 << a end", args = { 3 } },
  { name = "shl_zero", source = "return function(a, b) return a << b end", args = { 7, 0 } },
  { name = "shl_negative_count", source = "return function(a, b) return a << b end", args = { 8, -1 } },
  { name = "shl_large_count", source = "return function(a, b) return a << b end", args = { 1, 64 } },
  { name = "shr", source = "return function(a, b) return a >> b end", args = { 32, 2 } },
  { name = "shr_reg_const", source = "return function(a) return a >> 2 end", args = { 32 } },
  { name = "shr_const_reg", source = "return function(a) return 32 >> a end", args = { 2 } },
  { name = "shr_zero", source = "return function(a, b) return a >> b end", args = { -7, 0 } },
  { name = "shr_negative_count", source = "return function(a, b) return a >> b end", args = { 8, -1 } },
  { name = "shr_large_count", source = "return function(a, b) return a >> b end", args = { 1, 64 } },
  { name = "shr_negative_value", source = "return function(a, b) return a >> b end", args = { -8, 2 } },
  { name = "precedence_bitwise", source = "return function() return 1 | 2 & 4 end", args = {} },
  { name = "precedence_shift", source = "return function() return 1 + 2 << 3 end", args = {} },
  { name = "precedence_xor", source = "return function() return 1 | 3 ~ 1 & 2 end", args = {} },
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

local function runCase(functions, case)
  local record = { name = case.name, source = case.source }
  local candidate = functions[case.name]
  if type(candidate) ~= "function" then
    record.passed = false
    record.candidateOk = false
    record.candidateError = "missing app-compiled function"
    report.cases[#report.cases + 1] = record
    return
  end

  local referenceCallOk, referenceLoader, referenceLoadError = pcall(load, case.source, "gg_reference_" .. case.name)
  local referenceFunction
  if referenceCallOk and referenceLoader then
    local initOk, value = pcall(referenceLoader)
    if initOk and type(value) == "function" then
      referenceFunction = value
    else
      record.referenceLoadError = tostring(value)
    end
  else
    record.referenceLoadError = tostring(referenceLoadError or referenceLoader)
  end

  if referenceFunction then
    local referenceOk, referenceValue = invoke(referenceFunction, case.args)
    record.referenceOk = referenceOk
    if referenceOk then
      record.referenceType = type(referenceValue)
      record.referenceValue = tostring(referenceValue)
    else
      record.referenceError = tostring(referenceValue)
    end
  else
    record.referenceOk = false
  end

  local candidateOk, candidateValue = invoke(candidate, case.args)
  record.candidateOk = candidateOk
  if candidateOk then
    record.candidateType = type(candidateValue)
    record.candidateValue = tostring(candidateValue)
  else
    record.candidateError = tostring(candidateValue)
  end

  if referenceFunction and record.referenceOk == record.candidateOk then
    if record.referenceOk then
      record.passed = record.referenceType == record.candidateType
        and record.referenceValue == record.candidateValue
    else
      record.referenceErrorNormalized = normalizedError(record.referenceError)
      record.candidateErrorNormalized = normalizedError(record.candidateError)
      record.passed = record.referenceErrorNormalized == record.candidateErrorNormalized
    end
  else
    record.passed = false
  end
  report.cases[#report.cases + 1] = record
end

local function main()
  checkpoint("loading_app_chunk")
  local loadCallOk, loader, loadError = pcall(loadfile, chunkPath)
  if not loadCallOk or not loader then
    report.status = "app_chunk_load_failed"
    report.loadError = tostring(loadError or loader)
    checkpoint("app_chunk_load_failed")
    return
  end

  local initOk, functions = pcall(loader)
  if not initOk or type(functions) ~= "table" then
    report.status = "app_chunk_init_failed"
    report.loadError = tostring(functions)
    checkpoint("app_chunk_init_failed")
    return
  end
  if functions.suite ~= expectedSuite then
    report.status = "app_chunk_version_mismatch"
    report.loadError = "Expected fixture " .. expectedSuite .. ", found " .. tostring(functions.suite)
    checkpoint("app_chunk_version_mismatch")
    return
  end

  report.appChunkLoaded = true
  checkpoint("running_cases")
  for index, case in ipairs(cases) do
    report.currentCase = case.name
    local caseOk, caseError = pcall(runCase, functions, case)
    if not caseOk then
      report.cases[#report.cases + 1] = {
        name = case.name,
        passed = false,
        harnessError = tostring(caseError),
      }
    end
    checkpoint("case_" .. tostring(index) .. "_" .. case.name)
  end

  local passed = 0
  for _, record in ipairs(report.cases) do
    if record.passed then passed = passed + 1 end
  end
  report.summary = {
    total = #cases,
    recorded = #report.cases,
    passed = passed,
    failed = #report.cases - passed,
  }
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
  gg.alert("App compiler differential probe stopped\nStage " .. tostring(failedAt)
    .. "\n" .. tostring(mainError)
    .. (saved and "\nPartial report saved to " .. resultPath or "\nReport save failed: " .. tostring(report.saveError)))
else
  local summary = report.summary or { total = 0, passed = 0, failed = 0 }
  if report.saveError then
    gg.alert("App compiler probe could not save its report\n" .. tostring(report.saveError)
      .. "\nLast stage " .. tostring(report.stage))
  else
    gg.alert("App compiler probe saved to " .. resultPath .. "\nGG " .. tostring(report.version)
      .. "\nPassed " .. tostring(summary.passed) .. " / " .. tostring(summary.total)
      .. "\nStatus " .. tostring(report.status))
  end
end
