-- Semantic mock for the opt-in vmp.* helpers. This is not GameGuardian.
-- It models little-endian numeric memory, group search, result state and arena pages.
calls = {}
memory = {}
results = {}
realShape = false
memoryRanges = {}
local nextPage = 0x50000000
local widths = {[1] = 1, [2] = 2, [4] = 4}

-- Opt in to the result shape observed on official GG 101.1: a group search
-- expands to one record for every matched scalar, with an address, flags and
-- numeric value. The default keeps the earlier group-head shape for the basic
-- semantic tests.
function setRealGGShape(enabled) realShape = enabled and true or false end
function setMockRange(first, last, kind)
    memoryRanges[#memoryRanges + 1] = {start = first, ["end"] = last, type = kind}
end

local function log(line) calls[#calls + 1] = line end
local function widthOf(flags)
    local width = widths[flags]
    if not width then error("mock: unsupported flags " .. tostring(flags)) end
    return width
end
local function readInt(address, width)
    local value = 0
    for i = 0, width - 1 do value = value + (memory[address + i] or 0) * (2 ^ (8 * i)) end
    return value
end
local function writeInt(address, width, value)
    value = math.floor(tonumber(value))
    for i = 0, width - 1 do memory[address + i] = math.floor(value / (2 ^ (8 * i))) % 256 end
end

function poke(address, flags, value) writeInt(address, widthOf(flags), value) end
function peek(address, flags) return readInt(address, widthOf(flags)) end

local gg = {}
gg.VERSION = "101.1"
gg.VERSION_INT = 10101
gg.BUILD = 16142
gg.LANGUAGE = "en"
gg.TYPE_BYTE, gg.TYPE_WORD, gg.TYPE_DWORD = 1, 2, 4
gg.PROT_READ, gg.PROT_WRITE, gg.PROT_EXEC = 2, 1, 4

function gg.toast(text) log("toast(" .. tostring(text) .. ")") end
function gg.alert(text) log("alert(" .. tostring(text) .. ")") return 1 end
function gg.choice(items, selected, message) log("choice(" .. tostring(message) .. ")") return selected end
function gg.multiChoice(items, selected, message) log("multiChoice(" .. tostring(message) .. ")") return {} end
function gg.prompt(items, defaults) log("prompt()") return defaults or {} end
function gg.isVisible() return true end
function gg.setVisible(value) log("setVisible()") end
function gg.sleep(value) end

local function parseToken(token)
    local low, high = token:match("^(%d+)~(%d+)$")
    if low then return tonumber(low), tonumber(high) end
    local value = tonumber(token)
    if not value then error("mock: bad search token") end
    return value, value
end
local function parsePattern(pattern)
    local tokens = {}
    for part in tostring(pattern):gmatch("[^;]+") do
        local low, high = parseToken(part)
        tokens[#tokens + 1] = {low, high}
    end
    if #tokens == 0 then error("mock: empty pattern") end
    return tokens
end

function gg.clearResults()
    log("clearResults()")
    results = {}
end

function gg.searchNumber(pattern, flags)
    log("searchNumber(" .. tostring(pattern) .. "," .. tostring(flags) .. ")")
    local width = widthOf(flags)
    local tokens = parsePattern(pattern)
    local starts = {}
    for address in pairs(memory) do
        if address % width == 0 and memory[address] ~= nil then starts[#starts + 1] = address end
    end
    table.sort(starts)
    local matches = {}
    for _, address in ipairs(starts) do
        local ok = true
        for j, range in ipairs(tokens) do
            local at = address + (j - 1) * width
            if memory[at] == nil then ok = false break end
            local value = readInt(at, width)
            if value < range[1] or value > range[2] then ok = false break end
        end
        if ok then matches[#matches + 1] = address end
    end
    results = {}
    if realShape then
        for _, address in ipairs(matches) do
            for j = 1, #tokens do
                local at = address + (j - 1) * width
                results[#results + 1] = {address = at, flags = flags, value = readInt(at, width)}
            end
        end
    else
        for _, address in ipairs(matches) do results[#results + 1] = {address = address, flags = flags} end
    end
end

function gg.getResults(maximum)
    log("getResults(" .. tostring(maximum) .. ")")
    local out = {}
    for i = 1, math.min(tonumber(maximum), #results) do
        local row = results[i]
        out[i] = {address = row.address, flags = row.flags}
        if row.value ~= nil then out[i].value = row.value end
    end
    return out
end

function gg.getResultsCount()
    log("getResultsCount()")
    return #results
end

function gg.getRangesList()
    return memoryRanges
end

function gg.getValues(requests)
    log("getValues(" .. tostring(#requests) .. ")")
    local out = {}
    for i, entry in ipairs(requests) do
        local width = widthOf(entry.flags)
        out[i] = {address = entry.address, flags = entry.flags, value = readInt(entry.address, width)}
    end
    return out
end

function gg.setValues(entries)
    local parts = {}
    for i, entry in ipairs(entries) do
        local width = widthOf(entry.flags)
        writeInt(entry.address, width, entry.value)
        parts[i] = string.format("%s:%s=%s", tostring(entry.address), tostring(entry.flags), tostring(entry.value))
    end
    log("setValues(" .. table.concat(parts, ",") .. ")")
    return true
end

function gg.editAll(value, flags)
    log("editAll(" .. tostring(value) .. "," .. tostring(flags) .. ")")
    local width = widthOf(flags)
    for _, result in ipairs(results) do writeInt(result.address, width, tonumber(value)) end
    return #results
end

function gg.allocatePage(mode, address)
    log("allocatePage(" .. tostring(mode) .. "," .. tostring(address) .. ")")
    local base = nextPage
    nextPage = nextPage + 0x1000
    return base
end

function gg.copyMemory(from, to, bytes)
    log("copyMemory(" .. tostring(from) .. "," .. tostring(to) .. "," .. tostring(bytes) .. ")")
    local temporary = {}
    for i = 0, bytes - 1 do temporary[i] = memory[from + i] or 0 end
    for i = 0, bytes - 1 do memory[to + i] = temporary[i] end
    return true
end

package.loaded.gg = nil
_G.gg = gg
