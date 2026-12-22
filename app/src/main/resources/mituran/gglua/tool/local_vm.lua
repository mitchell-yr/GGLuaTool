-- Local VM v1. Only this file is compiled into the host chunk.
local image = "__LOCAL_VM_IMAGE_V1__"
local byte, char, concat = string.byte, string.char, table.concat
local unpack = table.unpack or unpack
local floor = math.floor
local max = math.max
local sformat, sgsub, sfind, ssub, slower = string.format, string.gsub, string.find, string.sub, string.lower
local function pack(...) return {n=select("#", ...), ...} end
local function invalid() error("Local VM: invalid image", 0) end

-- Verify the entire transport frame before any module or external call runs.
local function readImage()
    if #image < 6 or #image % 2 ~= 0 then invalid() end
    local lo, hi = 1, 0
    for i = 5, #image, 2 do
        lo = (lo + (byte(image, i) ~ byte(image, i+1))) % 65521
        hi = (hi + lo) % 65521
    end
    if lo ~= byte(image,1) + 256 * byte(image,2)
        or hi ~= byte(image,3) + 256 * byte(image,4) then invalid() end

    local pos = 5
    local function octet()
        if pos >= #image then invalid() end
        local n = byte(image, pos) ~ byte(image, pos+1)
        pos = pos + 2
        return n
    end
    local function uint()
        local n, mul = 0, 1
        for i = 1, 4 do
            local v = octet()
            n = n + (v % 128) * mul
            if v < 128 then return n end
            mul = mul * 128
        end
        invalid()
    end
    local function signed()
        local n = uint()
        if n % 2 == 0 then return n >> 1 end
        return -1 - (n >> 1)
    end
    local function text()
        local n, chunks, chars = uint(), {}, {}
        for i = 1, n do
            chars[#chars + 1] = char(octet())
            if #chars == 256 then
                chunks[#chunks + 1] = concat(chars)
                chars = {}
            end
        end
        chunks[#chunks + 1] = concat(chars)
        return concat(chunks)
    end
    local function program(depth)
        if depth > 48 then invalid() end
        local p = {params=uint(), captures={}, k={}, children={}, code={}}
        for i = 1, uint() do p.captures[i] = signed() end
        for i = 1, uint() do
            local t = uint()
            if t == 1 or t == 2 then p.k[i] = t == 2
            elseif t == 3 then p.k[i] = tonumber(text()) or invalid()
            elseif t == 4 then p.k[i] = text()
            elseif t ~= 0 then invalid() end
        end
        for i = 1, uint() do p.children[i] = program(depth + 1) end
        for i = 1, uint() do
            local tag = uint()
            local ins = {tag >> 3}
            for j = 1, tag % 8 do ins[j + 1] = signed() end
            p.code[i] = ins
        end
        return p
    end
    if uint() ~= 1 then invalid() end
    local units = {}
    for i = 1, uint() do
        local name = text()
        units[name] = program(0)
    end
    if pos ~= #image + 1 or not units[""] then invalid() end
    return units
end

local units = readImage()
local vmp_seed = 20261222
for i = 5, #image, 2 do
    vmp_seed = (vmp_seed * 48271 + byte(image, i) + byte(image, i + 1)) % 2147483647
end
image = nil

-- Experimental log-hardening helpers. The guest must opt in by calling vmp.*;
-- ordinary VM programs keep the original, minimal behaviour.
local vmp = {}
local VMP_WIDTH = {[1] = 1, [2] = 2, [4] = 4} -- gg.TYPE_BYTE / WORD / DWORD
local VMP_PAGE = 4096
local vmp_pages, vmp_page, vmp_used = {}, nil, 0
local vmp_rng = vmp_seed
if vmp_rng == 0 then vmp_rng = 1 end

local function vmp_error(message) error("vmp: " .. message, 0) end
local function vmp_number(value)
    -- GG's Lua may stringify 1024 as "1024.0" while desktop LuaJ's %.0f also
    -- adds ".0". Build plain unsigned decimal digits instead of relying on
    -- either host's numeric formatting. Values are exact integers <= 2^32 - 1.
    value = floor(value)
    if value == 0 then return "0" end
    local digits = {}
    while value > 0 do
        local quotient = floor(value / 10)
        digits[#digits + 1] = char(48 + (value - quotient * 10))
        value = quotient
    end
    local result = {}
    for i = #digits, 1, -1 do result[#result + 1] = digits[i] end
    return concat(result)
end
local function vmp_random(maximum)
    -- Private Park-Miller state; never advance the guest's math.random stream.
    -- Scale the state with integer arithmetic (the product fits signed 64-bit):
    -- real GG truncated vmp_rng / 2147483647 to zero, unlike desktop LuaJ.
    vmp_rng = (vmp_rng * 48271) % 2147483647
    return floor(((vmp_rng - 1) * maximum) / 2147483647)
end
local function vmp_alloc(bytes, alignment)
    bytes = floor(bytes)
    if bytes < 1 or bytes > VMP_PAGE then vmp_error("invalid allocation size") end
    alignment = alignment or 1
    if not vmp_page or vmp_used + bytes + alignment > VMP_PAGE then
        local address = gg.allocatePage(3, 0) -- PROT_READ + PROT_WRITE
        if type(address) ~= "number" then vmp_error("allocatePage failed") end
        vmp_page = {base = address, size = VMP_PAGE}
        vmp_pages[#vmp_pages + 1] = vmp_page
        vmp_used = 0
    end
    local remainder = vmp_used % alignment
    if remainder ~= 0 then vmp_used = vmp_used + alignment - remainder end
    if vmp_used + bytes > VMP_PAGE then
        local address = gg.allocatePage(3, 0)
        if type(address) ~= "number" then vmp_error("allocatePage failed") end
        vmp_page = {base = address, size = VMP_PAGE}
        vmp_pages[#vmp_pages + 1] = vmp_page
        vmp_used = 0
    end
    local address = vmp_page.base + vmp_used
    vmp_used = vmp_used + bytes
    return address
end
local function vmp_inside_arena(address)
    for i = 1, #vmp_pages do
        local page = vmp_pages[i]
        if address >= page.base and address < page.base + page.size then return true end
    end
    return false
end
local function vmp_byte_entries(entries, address, value, width)
    for i = 0, width - 1 do
        local part = floor(value / (2 ^ (8 * i))) % 256
        entries[#entries + 1] = {address = address + i, flags = 1, value = part}
    end
end
local function vmp_pattern_tokens(pattern, width)
    if type(pattern) ~= "string" or pattern == "" then vmp_error("group pattern must be a string") end
    local maximum = 2 ^ (8 * width) - 1
    local tokens, start = {}, 1
    while true do
        local at = sfind(pattern, ";", start, true)
        local raw = at and ssub(pattern, start, at - 1) or ssub(pattern, start)
        raw = sgsub(raw, "^%s*(.-)%s*$", "%1")
        local token = slower(raw)
        local value
        if sfind(token, "^0x%x+$") then
            value = tonumber(ssub(token, 3), 16)
        elseif sfind(token, "^%d+h$") then
            value = tonumber(ssub(token, 1, -2), 16)
        elseif sfind(token, "^%d+$") then
            value = tonumber(token, 10)
        elseif sfind(token, "^[0-9a-f]+$") then
            value = tonumber(token, 16)
        end
        if value == nil or value < 0 or value > maximum or value ~= floor(value) then
            vmp_error("unsupported group token")
        end
        tokens[#tokens + 1] = value
        if #tokens > 16 then vmp_error("too many group tokens") end
        if not at then break end
        start = at + 1
    end
    return tokens
end

local function vmp_writable_hits(hits)
    -- Real GG also reports file-backed read-only/executable copies of an
    -- initializer. They can match exactly but are not the live writable data.
    -- The mock has no getRangesList(), so only filter when the host exposes it.
    if #hits == 0 or type(gg.getRangesList) ~= "function" then return hits end
    local ok, ranges = pcall(gg.getRangesList)
    if not ok or type(ranges) ~= "table" then return hits end
    local writable = {}
    for i = 1, #ranges do
        local range = ranges[i]
        local kind = range and range.type
        local first = range and tonumber(range.start)
        local last = range and tonumber(range["end"])
        if type(kind) == "string" and sfind(kind, "w", 1, true) and first and last then
            writable[#writable + 1] = {first = first, last = last}
        end
    end
    if #writable == 0 then return hits end
    local kept = {}
    for i = 1, #hits do
        local address = hits[i].address
        for j = 1, #writable do
            local range = writable[j]
            if address >= range.first and address < range.last then
                kept[#kept + 1] = hits[i]
                break
            end
        end
    end
    return kept
end

-- Search only a coarse range for every position, then check exact values from
-- private VM code. The original group pattern is never passed to gg.searchNumber.
function vmp.searchGroup(pattern, typeFlag, options)
    options = options or {}
    local width = VMP_WIDTH[typeFlag]
    if not width then vmp_error("unsupported numeric type") end
    local tokens = vmp_pattern_tokens(pattern, width)
    local bits = width * 8
    local bucketBits = floor(options.bucketBits or math.min(8, bits))
    if bucketBits < 1 or bucketBits > bits then vmp_error("invalid bucketBits") end
    local bucketSize = 2 ^ bucketBits
    local coarse = {}
    for i = 1, #tokens do
        local low = floor(tokens[i] / bucketSize) * bucketSize
        local high = low + bucketSize - 1
        coarse[i] = vmp_number(low) .. "~" .. vmp_number(high)
    end
    -- Real GG expands a group search to one result record per matched value,
    -- not one per starting address. The cap therefore applies to raw records.
    local maxResults = floor(options.maxResults or 100000)
    if maxResults < 1 or maxResults > 100000 then vmp_error("invalid maxResults") end
    gg.clearResults()
    gg.searchNumber(concat(coarse, ";"), typeFlag)
    local rows = gg.getResults(maxResults)
    if type(rows) ~= "table" then vmp_error("getResults failed") end
    if #rows >= maxResults then vmp_error("coarse candidates reached maxResults") end
    if #rows == 0 then return {} end
    local candidates, seen = {}, {}
    for i = 1, #rows do
        local row = rows[i]
        local address = row and row.address
        if type(address) ~= "number" then vmp_error("invalid result record") end
        -- The real GG record has a numeric value. Keep only records that can
        -- be the first element; records from positions 2..N cannot start an
        -- exact match. Mock/group-head records have no value and are kept.
        local recorded = tonumber(row.value)
        if (recorded == nil or recorded == tokens[1]) and not seen[address] then
            seen[address] = true
            candidates[#candidates + 1] = row
        end
    end
    if #candidates == 0 then return {} end
    local requests = {}
    for i = 1, #candidates do
        local address = candidates[i] and candidates[i].address
        if type(address) ~= "number" then vmp_error("invalid result record") end
        for j = 1, #tokens do
            requests[#requests + 1] = {address = address + (j - 1) * width, flags = typeFlag}
        end
    end
    local observed = gg.getValues(requests)
    if type(observed) ~= "table" or #observed ~= #requests then vmp_error("getValues failed") end
    local hits = {}
    for i = 1, #candidates do
        local matches = true
        local first = (i - 1) * #tokens
        for j = 1, #tokens do
            local value = observed[first + j] and observed[first + j].value
            if tonumber(value) ~= tokens[j] then
                matches = false
                break
            end
        end
        if matches then
            hits[#hits + 1] = {address = candidates[i].address, flags = typeFlag}
        end
    end
    return vmp_writable_hits(hits)
end

-- Replace private, already-filtered result records. Bytes are staged in an
-- arena together with random candidate buffers, then moved with copyMemory.
function vmp.editAll(results, value, typeFlag, options)
    options = options or {}
    local width = VMP_WIDTH[typeFlag]
    if not width then vmp_error("unsupported numeric type") end
    if type(results) ~= "table" or #results == 0 then vmp_error("no private results") end
    local numeric = tonumber(value)
    local maximum = 2 ^ (width * 8) - 1
    if numeric == nil or numeric < 0 or numeric > maximum or numeric ~= floor(numeric) then
        vmp_error("invalid replacement value")
    end
    local count = floor(options.candidates or 4)
    if count < 1 or count > 16 then vmp_error("invalid candidate count") end
    local block = vmp_alloc(count * width, width)
    local actual = 1 + vmp_random(count)
    local candidates = {}
    for i = 1, count do
        if i == actual then
            candidates[i] = numeric
        else
            local decoy = vmp_random(maximum + 1)
            if decoy == numeric then decoy = (decoy + 1) % (maximum + 1) end
            candidates[i] = decoy
        end
    end
    local entries = {}
    for i = 1, count do
        vmp_byte_entries(entries, block + (i - 1) * width, candidates[i], width)
    end
    gg.setValues(entries)
    local source = block + (actual - 1) * width
    for i = 1, #results do
        local address = results[i] and results[i].address
        if type(address) ~= "number" then vmp_error("invalid private result") end
        gg.copyMemory(source, address, width)
    end
    return #results
end

-- Real search/editAll calls whose data lives only in the arena. Run this when
-- the guest is not relying on GameGuardian's current result set.
function vmp.decoyTransactions(count, options)
    options = options or {}
    count = floor(count or 3)
    if count < 1 or count > 32 then vmp_error("invalid decoy count") end
    local typeFlag = options.type or 4
    local width = VMP_WIDTH[typeFlag]
    if not width then vmp_error("unsupported numeric type") end
    local completed = 0
    for round = 1, count do
        local tokenCount = floor(options.tokens or (3 + vmp_random(2)))
        if tokenCount < 2 or tokenCount > 8 then vmp_error("invalid decoy tokens") end
        local maximum = 2 ^ (width * 8)
        local pattern, values = {}, {}
        for i = 1, tokenCount do
            local value = 1 + vmp_random(maximum - 1)
            values[i] = value
            pattern[i] = vmp_number(value)
        end
        local replacement = vmp_random(maximum)
        local base = vmp_alloc(tokenCount * width, width)
        local entries = {}
        for i = 1, tokenCount do
            entries[i] = {address = base + (i - 1) * width, flags = typeFlag, value = values[i]}
        end
        gg.setValues(entries)
        gg.clearResults()
        gg.searchNumber(concat(pattern, ";"), typeFlag)
        local hits = gg.getResults(1024)
        local safe = type(hits) == "table" and #hits > 0 and #hits < 1024
        if safe then
            for i = 1, #hits do
                local address = hits[i] and hits[i].address
                if type(address) ~= "number" or not vmp_inside_arena(address) then
                    safe = false
                    break
                end
            end
        end
        if safe then
            gg.editAll(vmp_number(replacement), typeFlag)
            completed = completed + 1
        else
            gg.clearResults()
        end
    end
    return completed
end

local libs = {gg=gg, string=string, math=math, table=table, vmp=vmp}
-- A fresh global table keeps VM bookkeeping private while exposing every standard
-- library/function that the actual GG host provides. Library tables stay live.
local host = _ENV
local env = {}
for name, value in pairs(host) do env[name] = value end
env._G = env
-- ggtool-only log-hardening primitives are opt-in; the GG host has no such global.
env.vmp = vmp
local hostRequire = host.require
local hostLoad, hostLoadfile, hostDofile = host.load, host.loadfile, host.dofile
if hostLoad then
    env.load = function(chunk, chunkname, mode, ...)
        if select("#", ...) > 0 then return hostLoad(chunk, chunkname, mode, ...) end
        return hostLoad(chunk, chunkname, mode, env)
    end
end
if hostLoadfile then
    env.loadfile = function(filename, mode, ...)
        if select("#", ...) > 0 then return hostLoadfile(filename, mode, ...) end
        return hostLoadfile(filename, mode, env)
    end
end
if hostDofile then
    env.dofile = function(filename)
        local fn, err = hostLoadfile(filename, "bt", env)
        if fn == nil then error(err, 2) end
        return fn()
    end
end

local function binary(op, x, y)
    if op == 1 then return x + y
    elseif op == 2 then return x - y
    elseif op == 3 then return x * y
    elseif op == 4 then return x / y
    elseif op == 5 then return x % y
    elseif op == 6 then return x ^ y
    elseif op == 7 then return x // y
    elseif op == 8 then return x & y
    elseif op == 9 then return x | y
    elseif op == 10 then return x ~ y
    elseif op == 11 then return x << y
    elseif op == 12 then return x >> y end
    invalid()
end

-- Captured locals point at live registers until a scope exits. All sibling
-- functions share the same cell, even after the register has been reused.
local function bind(p, up)
    local code, k = p.code, p.k
    return function(...)
        local r, open, args = {}, {}, pack(...)
        local pc, top = 1, p.params
        for i = 1, p.params do r[i-1] = args[i] end
        local function val(i)
            if i < 0 then return k[-i] end
            return r[i]
        end
        local function object(i)
            if i >= 0 then return r[i] end
            local cell = up[-1-i]
            return cell[1][cell[2]]
        end
        local function close(first)
            for i, cell in pairs(open) do
                if i >= first then
                    cell[1], cell[2] = {r[i]}, 1
                    open[i] = nil
                end
            end
        end
        local function put(first, count, values)
            if count < 0 then count = values.n end
            for i = 1, count do r[first+i-1] = values[i] end
            top = first + count
        end
        while true do
            local row = code[pc]
            local op, a, b, c, d = row[1], row[2], row[3], row[4], row[5]
            pc = pc + 1
            if op == 1 then r[a] = val(b)
            elseif op == 2 then
                for i = a, b do r[i] = nil end
            elseif op == 3 then
                r[a] = b ~= 0
                pc = pc + c
            elseif op == 4 then
                local cell = up[b]
                r[a] = cell[1][cell[2]]
            elseif op == 5 then
                local cell = up[b]
                cell[1][cell[2]] = r[a]
            elseif op == 6 then r[a] = object(b)[val(c)]
            elseif op == 7 then object(a)[val(b)] = val(c)
            elseif op == 8 then r[a] = {}
            elseif op == 9 then
                local self, key = r[b], val(c)
                r[a+1], r[a] = self, self[key]
            elseif op == 10 then
                if b == 0 then b = top - a - 1 end
                for i = 1, b do r[a][c+i] = r[a+i] end
            elseif op == 11 then r[a] = binary(d, val(b), val(c))
            elseif op == 12 then
                if c == 1 then r[a] = -r[b]
                elseif c == 2 then r[a] = not r[b]
                elseif c == 3 then r[a] = #r[b]
                else r[a] = ~r[b] end
            elseif op == 13 then
                local s = r[c]
                for i = c-1, b, -1 do s = r[i] .. s end
                r[a] = s
            elseif op == 14 then
                if b >= 0 then close(b) end
                pc = a
            elseif op == 15 then
                local x, y, ok = val(a), val(b)
                if d == 0 then ok = x == y
                elseif d == 1 then ok = x < y
                else ok = x <= y end
                if ok ~= (c ~= 0) then pc = pc + 1 end
            elseif op == 16 then
                if (not not r[a]) ~= (b ~= 0) then pc = pc + 1
                elseif c >= 0 then r[c] = r[a] end
            elseif op == 17 or op == 18 then
                if b < 0 then b = top - a - 1 end
                if op == 18 then
                    close(0)
                    return r[a](unpack(r, a+1, a+b))
                end
                put(a, c, pack(r[a](unpack(r, a+1, a+b))))
            elseif op == 19 then
                if b < 0 then b = top - a end
                close(0)
                return unpack(r, a, a+b-1)
            elseif op == 20 then
                for i = a, a+2 do
                    if type(r[i]) ~= "number" then r[i] = assert(tonumber(r[i]), "invalid for range") end
                end
                r[a], pc = r[a] - r[a+2], b
            elseif op == 21 then
                local limit, step = r[a+1], r[a+2]
                local i = step + r[a]
                if (step > 0 and i <= limit) or (step <= 0 and i >= limit) then
                    r[a], r[a+3], pc = i, i, b
                end
            elseif op == 22 then
                put(a+3, b, pack(r[a](r[a+1], r[a+2])))
            elseif op == 23 then
                if r[a+1] ~= nil then r[a], pc = r[a+1], b end
            elseif op == 24 then
                local child, captured = p.children[b], {}
                for i, slot in ipairs(child.captures) do
                    if slot < 0 then captured[i-1] = up[-1-slot]
                    else
                        if not open[slot] then open[slot] = {r, slot} end
                        captured[i-1] = open[slot]
                    end
                end
                r[a] = bind(child, captured)
            elseif op == 25 then
                if b < 0 then b = max(0, args.n - p.params) end
                for i = 1, b do r[a+i-1] = args[p.params+i] end
                top = a + b
            elseif op == 26 then r[a] = env[val(b)]
            elseif op == 27 then env[val(a)] = val(b)
            elseif op == 28 then r[a] = libs[val(b)][val(c)]
            elseif op ~= 29 then invalid() end
        end
    end
end

local loaded, loading = {}, {}
env.require = function(name)
    if loaded[name] ~= nil then return loaded[name] end
    local module = units[name]
    if not module or name == "" then
        if hostRequire then return hostRequire(name) end
        error("module '" .. tostring(name) .. "' not found", 2)
    end
    if loading[name] then error("loop or previous error loading module '" .. tostring(name) .. "'", 0) end
    loading[name] = true
    local ok, result = pcall(bind(module, {}), name)
    loading[name] = nil
    if not ok then error(result, 0) end
    if result == nil then result = true end
    loaded[name] = result
    local package = host.package
    if type(package) == "table" and type(package.loaded) == "table" then package.loaded[name] = result end
    return result
end
return bind(units[""], {})(...)
