-- Loads the app-compiled .luac in GG and records runtime results.
local chunkPath = "/sdcard/Download/gg_lua_app_compiler_probe.luac"
local resultPath = "/sdcard/Download/gg_lua_app_compiler_probe_results.lua"
local report = { version = gg.VERSION, cases = {} }

local loader, loadError = loadfile(chunkPath)
if not loader then
  report.loadOk = false
  report.loadError = tostring(loadError)
else
  local chunkOk, functions = pcall(loader)
  report.loadOk = chunkOk
  if not chunkOk then
    report.loadError = tostring(functions)
  else
    local cases = {
      { name = "idiv_positive", expected = "2", run = function() return functions.idiv_positive(7, 3) end },
      { name = "idiv_negative", expected = "-3", run = function() return functions.idiv_negative(-7, 3) end },
      { name = "div_first_integer", expected = "1", run = function() return functions.div_first_integer(3, 2.0) end },
      { name = "div_first_float", expected = "1.5", run = function() return functions.div_first_float(3.0, 2) end },
      { name = "add_first_integer", expected = "5.5", run = function() return functions.add_first_integer(3, 2.5) end },
      { name = "add_first_float", expected = "5.5", run = function() return functions.add_first_float(2.5, 3) end },
      { name = "bnot", expected = "-1", run = function() return functions.bnot(0) end },
      { name = "band", expected = "2", run = function() return functions.band(6, 3) end },
      { name = "band_reg_const", expected = "2", run = function() return functions.band_reg_const(6) end },
      { name = "band_const_reg", expected = "2", run = function() return functions.band_const_reg(6) end },
      { name = "bor", expected = "5", run = function() return functions.bor(4, 1) end },
      { name = "bxor", expected = "5", run = function() return functions.bxor(6, 3) end },
      { name = "shl", expected = "32", run = function() return functions.shl(1, 5) end },
      { name = "shl_reg_const", expected = "12", run = function() return functions.shl_reg_const(3) end },
      { name = "shl_const_reg", expected = "16", run = function() return functions.shl_const_reg(3) end },
      { name = "shr", expected = "8", run = function() return functions.shr(32, 2) end },
      { name = "shr_reg_const", expected = "8", run = function() return functions.shr_reg_const(32) end },
      { name = "shr_const_reg", expected = "8", run = function() return functions.shr_const_reg(2) end },
    }
    for _, case in ipairs(cases) do
      local ok, value = pcall(case.run)
      local record = { name = case.name, expected = case.expected, ok = ok }
      if ok then
        record.value = tostring(value)
        record.passed = record.value == case.expected
      else
        record.error = tostring(value)
        record.passed = false
      end
      report.cases[#report.cases + 1] = record
    end
  end
end

local saved, saveError = gg.saveVariable(report, resultPath)
if saved then
  gg.alert("App compiler probe saved to " .. resultPath .. "\nGG " .. tostring(report.version))
else
  gg.alert("Could not save app compiler probe\n" .. tostring(saveError))
end
