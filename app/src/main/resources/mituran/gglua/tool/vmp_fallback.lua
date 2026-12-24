--[[ ggtool compile-time vmp fallback. This text is inserted only into a
     downgraded compilation; the user's source file is never changed.
     It deliberately uses only documented, ordinary Lua and GG APIs. ]]
vmp = (function()
    local WIDTH = {[1] = 1, [2] = 2, [4] = 4}
    local floor = math.floor
    local function fail(message) error("vmp: " .. message, 0) end
    local function numberText(value)
        value = floor(value)
        if value == 0 then return "0" end
        local digits = {}
        while value > 0 do
            local quotient = floor(value / 10)
            digits[#digits + 1] = string.char(48 + (value - quotient * 10))
            value = quotient
        end
        local result = {}
        for i = #digits, 1, -1 do result[#result + 1] = digits[i] end
        return table.concat(result)
    end
    local function tokensOf(pattern, width)
        if type(pattern) ~= "string" or pattern == "" then fail("group pattern must be a string") end
        local maximum = 2 ^ (8 * width) - 1
        local tokens, start = {}, 1
        while true do
            local at = string.find(pattern, ";", start, true)
            local raw = at and string.sub(pattern, start, at - 1) or string.sub(pattern, start)
            raw = string.match(raw, "^%s*(.-)%s*$") or raw
            local token = string.lower(raw)
            local value
            if string.find(token, "^0x%x+$") then
                value = tonumber(string.sub(token, 3), 16)
            elseif string.find(token, "^%d+h$") then
                value = tonumber(string.sub(token, 1, -2), 16)
            elseif string.find(token, "^%d+$") then
                value = tonumber(token, 10)
            elseif string.find(token, "^[0-9a-f]+$") then
                value = tonumber(token, 16)
            end
            if value == nil or value < 0 or value > maximum or value ~= floor(value) then
                fail("unsupported group token")
            end
            tokens[#tokens + 1] = value
            if #tokens > 16 then fail("too many group tokens") end
            if not at then break end
            start = at + 1
        end
        return tokens
    end
    local function writableHits(hits)
        if #hits == 0 or type(gg.getRangesList) ~= "function" then return hits end
        local ok, ranges = pcall(gg.getRangesList)
        if not ok or type(ranges) ~= "table" then return hits end
        local writable = {}
        for i = 1, #ranges do
            local range = ranges[i]
            local kind = range and range.type
            local first = range and tonumber(range.start)
            local last = range and tonumber(range["end"])
            if type(kind) == "string" and string.find(kind, "w", 1, true) and first and last then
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
    local api = {}
    function api.searchGroup(pattern, typeFlag, options)
        options = options or {}
        local width = WIDTH[typeFlag]
        if not width then fail("unsupported numeric type") end
        local values = tokensOf(pattern, width)
        local bits = width * 8
        local bucketBits = floor(options.bucketBits or math.min(8, bits))
        if bucketBits < 1 or bucketBits > bits then fail("invalid bucketBits") end
        local maxResults = floor(options.maxResults or 100000)
        if maxResults < 1 or maxResults > 100000 then fail("invalid maxResults") end
        gg.clearResults()
        gg.searchNumber(pattern, typeFlag)
        local rows = gg.getResults(maxResults)
        if type(rows) ~= "table" then fail("getResults failed") end
        if #rows >= maxResults then fail("coarse candidates reached maxResults") end
        if #rows == 0 then return {} end
        local hits, seen = {}, {}
        for i = 1, #rows do
            local row = rows[i]
            local address = row and row.address
            if type(address) ~= "number" then fail("invalid result record") end
            local recorded = tonumber(row.value)
            if (recorded == nil or recorded == values[1]) and not seen[address] then
                seen[address] = true
                hits[#hits + 1] = {address = address, flags = typeFlag}
            end
        end
        return writableHits(hits)
    end
    function api.editAll(results, value, typeFlag, options)
        local width = WIDTH[typeFlag]
        if not width then fail("unsupported numeric type") end
        if type(results) ~= "table" or #results == 0 then fail("no private results") end
        local numeric = tonumber(value)
        local maximum = 2 ^ (8 * width) - 1
        if numeric == nil or numeric < 0 or numeric > maximum or numeric ~= floor(numeric) then
            fail("invalid replacement value")
        end
        local entries = {}
        for i = 1, #results do
            local address = results[i] and results[i].address
            if type(address) ~= "number" then fail("invalid private result") end
            entries[i] = {address = address, flags = typeFlag, value = numberText(numeric)}
        end
        gg.setValues(entries)
        return #results
    end
    function api.decoyTransactions(count, options)
        options = options or {}
        count = floor(count or 3)
        if count < 1 or count > 32 then fail("invalid decoy count") end
        local typeFlag = options.type or 4
        if not WIDTH[typeFlag] then fail("unsupported numeric type") end
        local tokenCount = floor(options.tokens or 3)
        if tokenCount < 2 or tokenCount > 8 then fail("invalid decoy tokens") end
        --[[ No anti-log decoys are needed or simulated in the ordinary build.
             Returning the requested count keeps the guest's control flow intact. ]]
        return count
    end
    return api
end)();
