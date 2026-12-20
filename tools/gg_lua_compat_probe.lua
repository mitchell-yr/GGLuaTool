-- Run this script in the target GameGuardian build.
-- It records both runtime results and GG-generated chunks for the compiler test oracle.

local cases = {
  { name = "idiv_positive", source = "return function(a, b) return a // b end", args = { 7, 3 } },
  { name = "idiv_negative", source = "return function(a, b) return a // b end", args = { -7, 3 } },
  { name = "band", source = "return function(a, b) return a & b end", args = { 6, 3 } },
  { name = "bor", source = "return function(a, b) return a | b end", args = { 4, 1 } },
  { name = "bxor", source = "return function(a, b) return a ~ b end", args = { 6, 3 } },
  { name = "bnot", source = "return function(a) return ~a end", args = { 0 } },
  { name = "shl", source = "return function(a, b) return a << b end", args = { 1, 5 } },
  { name = "shr", source = "return function(a, b) return a >> b end", args = { 32, 2 } },
  { name = "band_reg_const", source = "return function(a) return a & 3 end", args = { 6 } },
  { name = "band_const_reg", source = "return function(a) return 3 & a end", args = { 6 } },
  { name = "shl_reg_const", source = "return function(a) return a << 2 end", args = { 3 } },
  { name = "shl_const_reg", source = "return function(a) return 2 << a end", args = { 3 } },
  { name = "shr_reg_const", source = "return function(a) return a >> 2 end", args = { 32 } },
  { name = "shr_const_reg", source = "return function(a) return 32 >> a end", args = { 2 } },
  { name = "precedence_bitwise", source = "return function() return 1 | 2 & 4 end", args = {} },
  { name = "precedence_shift", source = "return function() return 1 + 2 << 3 end", args = {} },
  { name = "precedence_xor", source = "return function() return 1 | 3 ~ 1 & 2 end", args = {} },
  { name = "numeric_first_integer", source = "return function(a, b) return a / b end", args = { 3, 2.0 } },
  { name = "numeric_first_float", source = "return function(a, b) return a / b end", args = { 3.0, 2 } },
  { name = "numeric_add_first_integer", source = "return function(a, b) return a + b end", args = { 3, 2.5 } },
  { name = "numeric_add_first_float", source = "return function(a, b) return a + b end", args = { 2.5, 3 } },
}

local function toHex(binary)
  local encoded = {}
  for i = 1, #binary do
    encoded[i] = string.format("%02X", string.byte(binary, i))
  end
  return table.concat(encoded)
end

local report = { version = gg.VERSION, cases = {} }

for _, case in ipairs(cases) do
  local record = { name = case.name, source = case.source }
  local loader, loadError = load(case.source, "gg_probe_" .. case.name)
  if loader then
    local ok, fnOrError = pcall(loader)
    if ok and type(fnOrError) == "function" then
      local fn = fnOrError
      local callOk, value
      if #case.args == 2 then
        callOk, value = pcall(fn, case.args[1], case.args[2])
      elseif #case.args == 1 then
        callOk, value = pcall(fn, case.args[1])
      else
        callOk, value = pcall(fn)
      end
      record.ok = callOk
      if callOk then
        record.value = tostring(value)
      else
        record.error = tostring(value)
      end
      local dumpOk, chunkOrError = pcall(string.dump, fn)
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

local outputPath = "/sdcard/Download/gg_lua_compat_probe_results.lua"
local saved, saveError = gg.saveVariable(report, outputPath)
if saved then
  gg.alert("Probe results saved to " .. outputPath .. "\nGG version " .. tostring(report.version))
else
  gg.alert("Could not save probe results\n" .. tostring(saveError))
end
