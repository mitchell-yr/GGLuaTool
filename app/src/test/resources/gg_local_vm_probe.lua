-- Offline smoke test. Does not access a target or the filesystem.
local function counter(start)
    return function(delta)
        start = start + delta
        return start
    end
end
local sum = counter(7)
local values = {1, 2, 3}
for i, n in ipairs(values) do sum(i * n) end
local function echo(...) return select("#", ...), ... end
local n, a, b, c = echo(4, nil, 6)
local mask = ((sum(2) << 2) | 1) ~ 8
local total = 0
for i = 5, 1, -2 do total = total + i end
assert(mask == 85 and total == 9, "loop")
assert(n == 3 and a == 4 and b == nil and c == 6, "args")
assert(19 // 3 == 6 and 19 % 3 == 1 and (9007199254740993 & 1) == 1, "number")
assert(string.byte("\255") == 255 and #("中文") == 6, "bytes")
local threshold = math.floor(41.75) + mask + total
assert(threshold == 135, "threshold")
gg.toast("VM 计算完成")
gg.alert("Local VM PASS | " .. threshold .. " | GG " .. gg.VERSION)
return mask, threshold
