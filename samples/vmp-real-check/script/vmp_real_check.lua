-- Run inside ggtool's protected Local Lua VM, attached to com.ggtool.vmpfixture.
-- It deliberately opts in to the experimental vmp.* primitives.

local PREFIX = "VMPREAL "
local EXPECTED_COUNT = 1
local EXPECTED_DECOYS = 2
local EXPECTED_WRITTEN = 1
local REPLACEMENT = 12648430 -- 0x00C0FFEE
local PATTERN = "1121;555;0x4f;888;2468;1357"
local TARGET_PACKAGE = "com.ggtool.vmpfixture"

local notes = {}
local function note(message)
    notes[#notes + 1] = message
    print(PREFIX .. message)
end

local savedRanges = gg.getRanges()
local targetPackage = gg.getTargetPackage()
note("targetPackage=" .. tostring(targetPackage))
note("rangesBefore=" .. tostring(savedRanges))

if targetPackage ~= TARGET_PACKAGE then
    gg.alert("VMP 真机验证\n请先在 GG 中选择进程：" .. TARGET_PACKAGE ..
        "\n当前目标：" .. tostring(targetPackage))
    return
end

local hits, decoys, written, readBack
local readBackMatches = false
local ok, failure = pcall(function()
    -- allocatePage() pages are outside GG's default ranges. The previous real
    -- probe showed that selecting all positive range bits includes those pages.
    gg.setRanges(0x7FFFFFFF)
    note("rangesActive=" .. tostring(gg.getRanges()))

    -- Official GG reports one raw record per matched value. The six coarse
    -- buckets produced about 19k raw records on the test device, so allow the
    -- documented upper limit here; the search still fails closed if reached.
    hits = vmp.searchGroup(PATTERN, gg.TYPE_DWORD, {bucketBits = 8, maxResults = 100000})
    note("hits=" .. tostring(#hits))
    if #hits ~= EXPECTED_COUNT then
        error("expected " .. EXPECTED_COUNT .. " private hit(s), got " .. #hits, 0)
    end
    if hits[1] and hits[1].address then
        note("hitAddress=" .. tostring(hits[1].address))
    end

    -- May overwrite GG's native result list. hits is a private VM table, so
    -- the real write below does not depend on GG's current selection.
    decoys = vmp.decoyTransactions(EXPECTED_DECOYS, {type = gg.TYPE_DWORD, tokens = 3})
    note("decoys=" .. tostring(decoys))

    written = vmp.editAll(hits, REPLACEMENT, gg.TYPE_DWORD, {candidates = 4})
    note("written=" .. tostring(written))

    local rows = gg.getValues({{address = hits[1].address, flags = gg.TYPE_DWORD}})
    readBack = rows and rows[1] and tonumber(rows[1].value)
    readBackMatches = readBack == REPLACEMENT
    -- Do not echo the replacement or the read-back value: script diagnostics
    -- themselves are logged too. The App's own live UI/log is the external check.
    note("readBackMatches=" .. tostring(readBackMatches))

    if decoys ~= EXPECTED_DECOYS then
        error("expected " .. EXPECTED_DECOYS .. " completed decoys, got " .. tostring(decoys), 0)
    end
    if written ~= EXPECTED_WRITTEN then
        error("expected " .. EXPECTED_WRITTEN .. " write, got " .. tostring(written), 0)
    end
    if not readBackMatches then
        error("read-back mismatch", 0)
    end
end)

-- Always clean up GG-side state before reporting or alerting.
gg.clearResults()
gg.setRanges(savedRanges)
note("rangesAfter=" .. tostring(gg.getRanges()))

if ok then
    note("RESULT=PASS")
    local summary = table.concat(notes, "\n")
    gg.alert("VMP 真机验证  PASS\n" .. summary ..
        "\n\n请看 app：T0 应已改变，其余 target 与 shadow 应保持初始值。")
    return #hits, decoys, written
end

note("RESULT=FAIL " .. tostring(failure))
gg.alert("VMP 真机验证  FAIL\n" .. tostring(failure) .. "\n\n" .. table.concat(notes, "\n"))
return
