-- Local VM v1. Only this file is compiled into the host chunk.
local image = "__LOCAL_VM_IMAGE_V1__"
local byte, char, concat = string.byte, string.char, table.concat
local unpack = table.unpack or unpack
local max = math.max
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
image = nil
local libs = {gg=gg, string=string, math=math, table=table}
-- A fresh global table keeps VM bookkeeping private while exposing every standard
-- library/function that the actual GG host provides. Library tables stay live.
local host = _ENV
local env = {}
for name, value in pairs(host) do env[name] = value end
env._G = env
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
