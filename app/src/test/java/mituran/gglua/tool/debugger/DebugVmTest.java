package mituran.gglua.tool.debugger;

import org.junit.Test;
import org.luaj.vm2.Globals;
import java.util.*;
import java.util.concurrent.*;
import java.util.function.Function;
import static mituran.gglua.tool.debugger.DebugVm.Step.*;
import static org.junit.Assert.*;

public class DebugVmTest implements DebugVm.Host {
    private final StringBuilder output = new StringBuilder();
    private final Globals globals = DebugRuntime.create(output::append);
    private final DebugVm vm = new DebugVm(globals, this, false);
    private Function<DebugVm.Pause, DebugVm.Step> action;
    private final List<Integer> lines = new ArrayList<>();
    private List<DebugVm.Location> error;
    private List<List<DebugValues.Row>> snapshot;

    @Override public DebugVm.Step paused(DebugVm.Pause p) {
        lines.add(p.frames.get(0).line());
        return action.apply(p);
    }
    @Override public void failed(String message, List<DebugVm.Location> frames, List<List<DebugValues.Row>> rows) {
        error = frames;
        snapshot = rows;
        output.append(message);
    }
    private void run(String source) {
        vm.run("code.lua", Collections.singletonMap("code.lua", source));
        assertNull(output.toString(), error);
    }
    private static DebugValues.Row find(DebugVm.Pause p, int frame, String name) {
        return p.values.page(frame, 0, 0).rows().stream().filter(r -> r.name().equals(name))
                .findFirst().orElseThrow(() -> new AssertionError("missing " + name));
    }

    @Test public void exampleAndStaleHandle() {
        vm.breakpoint("code.lua", 8, true);
        DebugValues[] old = new DebugValues[1];
        action = p -> {
            if (p.sequence == 1) { old[0]=p.values; return INTO; }
            if (p.sequence == 2) {
                assertEquals(2, p.frames.size());
                assertEquals("参数",find(p,0,"b").group());
                p.values.set(find(p,0,"b").handle(), "整数","40");
                assertEquals("20",find(p,1,"y").text());
                try { old[0].set(1,"整数","5"); fail(); } catch (IllegalStateException expected) {}
                return OVER;
            }
            if (p.sequence == 3) { assertEquals("50",find(p,0,"result").text()); return OUT; }
            assertEquals("50", find(p,0,"z").text());
            return RUN;
        };
        run("local function add(a,b)\n local result = a + b\n return result\nend\n\nlocal x=10\nlocal y=20\nlocal z=add(x,y)\nprint(z)");
        assertEquals(Arrays.asList(8,2,3,9),lines);
        assertEquals("50\n",output.toString());
    }

    @Test public void shadowClosureGlobalsAndTable() {
        vm.breakpoint("code.lua",7,true);
        action = p -> {
            List<DebugValues.Row> vars = p.values.page(0,0,0).rows();
            DebugValues.Row inner = vars.stream().filter(r->r.name().equals("x")).reduce((a,b)->b).get();
            p.values.set(inner.handle(),"整数","99");
            assertEquals("2",find(p,0,"x").text());
            p.values.set(find(p,0,"y").handle(),"整数","0x20000000000001");
            p.values.set(find(p,0,"total").handle(),"整数","7");
            int table = find(p,0,"data").handle();
            p.values.add(table, false, "x","整数","12");
            assertEquals(2,p.values.page(0,table,0).rows().size());
            p.values.undo();
            assertEquals(1,p.values.page(0,table,0).rows().size());
            return RUN;
        };
        run("local y=1\nlocal function read() return y end\ntotal=0\nlocal function test()\n local x=2; local x=3\n local data={};data.self=data\n print(x,y,total,data.x)\nend\ntest()\nprint(read())");
        assertEquals("99\t9007199254740993\t7\tnil\n9007199254740993\n",output.toString());
    }

    @Test public void moduleAndStepOver() {
        vm.breakpoint("modules/test.lua",2,true);
        action = p -> {
            if (p.sequence == 1) { assertEquals("modules/test.lua", p.frames.get(0).file()); return OVER; }
            assertEquals("5",find(p,0,"x").text());
            return RUN;
        };
        Map<String,String> files = new HashMap<>();
        files.put("code.lua","print(require('test'))");
        files.put("modules/test.lua","local function f() return 5 end\nlocal x=f()\nreturn x");
        vm.run("code.lua", files);
        assertEquals(Arrays.asList(2,3),lines);
        assertEquals("5\n",output.toString());
    }

    @Test public void loopReentryAndPcall() {
        vm.breakpoint("code.lua",2,true);
        action = p -> RUN;
        run("for i=1,100 do\n pcall(error,'expected')\nend");
        assertEquals(100,lines.size());
    }

    @Test public void capturesOnlyEscapingErrorBeforeUnwind() {
        vm.run("code.lua", Collections.singletonMap("code.lua",
                "pcall(function() error('handled') end)\nlocal function f()\n local foo=23\n error('boom')\nend\nf()"));
        assertTrue(output.toString(),output.toString().contains("boom"));
        assertEquals(4,error.get(0).line());
        assertEquals(2,error.size());
        assertEquals("23",snapshot.get(0).get(0).text());
        assertFalse(snapshot.get(0).get(0).editable());
    }

    @Test(timeout=5000) public void singleLineLoopAndStop() throws Exception {
        CountDownLatch seen = new CountDownLatch(1);
        action = p -> {if (p.sequence == 3) seen.countDown(); return RUN;};
        vm.breakpoint("code.lua",1,true);
        FutureTask<Integer> task = new FutureTask<>(() -> {
            try { run("while true do end"); return 1; }
            catch (DebugVm.Stop stop) { return stop.code; }
        });
        Thread worker = new Thread(task);
        worker.setDaemon(true);
        worker.start();
        try { assertTrue(seen.await(2,TimeUnit.SECONDS)); } finally { vm.stop(); }
        assertEquals(-1,task.get(1, TimeUnit.SECONDS).intValue());
    }

    @Test public void limitsLoadersAndHandlesTailCalls() {
        vm.pause();
        action = p -> RUN;
        run("assert(not luajava and not debug and not loadfile and not io)\nassert(not pcall(require,'java.lang.String'))\nlocal function f(i) if i == 0 then return 7 end return f(i-1) end\nprint(f(500))");
        assertEquals("7\n",output.toString());
        assertEquals(Collections.singletonList(1),lines);
    }

    @Test public void signedBoundsAndBitPatterns() {
        for (String n : new String[]{"-9223372036854775808","9223372036854775807","9007199254740993"})
            assertEquals(n,DebugValues.parse("整数",n).tojstring());
        assertEquals("-1",DebugValues.parse("整数","0xffffffffffffffff").tojstring());
        assertEquals("-9223372036854775808",DebugValues.parse("整数","0x8000000000000000").tojstring());
        for (String n : new String[]{"-9223372036854775809","9223372036854775808","0x10000000000000000","3.5"}) {
            try { DebugValues.parse("整数",n); fail(n); } catch (IllegalArgumentException expected) {}
        }
        assertEquals("0.123456789123",DebugValues.describe(DebugValues.parse("浮点","0.123456789123")));
    }

    @Test public void recursiveCallerHasItsOwnBinding() {
        vm.breakpoint("code.lua",3,true);
        action=p->{
            if (p.sequence==1) {
                assertEquals(5,p.frames.size());
                assertEquals("0",find(p,0,"n").text());
                assertEquals("1",find(p,1,"n").text());
                p.values.set(find(p,0,"n").handle(),"整数","10");
                return OUT;
            }
            assertEquals(4,p.frames.size());
            assertEquals("1",find(p,0,"n").text());
            return RUN;
        };
        run("local function sum(n)\n if n==0 then\n  return n\n end\n local result=sum(n-1)\n return n+result\nend\nprint(sum(3))");
        assertEquals(Arrays.asList(3,6),lines);
        assertEquals("16\n",output.toString());
    }

    @Test(timeout=5000) public void coroutineStepFollowsYieldAndReturnsToCaller() {
        vm.breakpoint("code.lua",3,true);
        action=p->{
            assertEquals(1,p.values.activeFrames);
            if(p.sequence<3) {
                assertEquals(2,p.frames.size());
                assertTrue(p.frames.get(1).name().contains("挂起协程"));
                assertFalse(find(p,1,"outer").editable());
                try {p.values.preview(1,"outer=4");fail();} catch(IllegalArgumentException expected) {}
            }
            if (p.sequence==1) return OVER;
            if (p.sequence==2) {
                assertEquals("7",find(p,0,"inner").text());
                return OUT;
            }
            assertEquals("23",find(p,0,"outer").text());
            return RUN;
        };
        run("local co=coroutine.create(function()\n local inner=7\n coroutine.yield(inner)\n return inner+1\nend)\nlocal outer=23\nprint(coroutine.resume(co))\nprint(coroutine.resume(co))\nprint(outer)");
        assertEquals(Arrays.asList(3,4,9),lines);
        assertEquals("true\t7\ntrue\t8\n23\n",output.toString());
    }

    @Test(timeout=5000) public void endingSessionReleasesSuspendedCoroutine() throws Exception {
        Thread[] co={null};
        vm.breakpoint("code.lua",2,true);
        action=p->{co[0]=Thread.currentThread(); return RUN;};
        run("local co=coroutine.create(function()\n coroutine.yield(10)\nend)\nassert(coroutine.resume(co))");
        assertNotNull(co[0]);
        co[0].join(1000);
        assertFalse(co[0].isAlive());
    }

    @Test public void typedKeysPagingAndRawAccess() {
        vm.breakpoint("code.lua",6,true);
        action=p->{
            int table=find(p,0,"t").handle();
            assertTrue(p.values.page(0,table,0).more());
            assertEquals(100,p.values.page(0,table,100).rows().size());
            DebugValues.Page end=p.values.page(0,table,200);
            assertTrue(end.more());
            DebugValues.Row n=end.rows().stream().filter(r->r.name().equals("[300]")).findFirst().get();
            assertEquals(n.handle(),p.values.page(0,table,200).rows().get(99).handle());
            p.values.set(n.handle(),"整数","77");
            assertEquals("300",p.values.page(0,table,200).rows().get(99).old());
            DebugValues.Page tail=p.values.page(0,table,300);
            assertTrue(tail.rows().stream().anyMatch(r->r.name().equals("[\"300\"]") && r.text().equals("s")));
            assertTrue(tail.rows().stream().anyMatch(r->r.text().equals(find(p,0,"t").text())));
            return RUN;
        };
        run("local t={}\nfor i=1,300 do t[i]=i end\nt['300']='s'\nt.self=t\nsetmetatable(t,{__index=error,__len=error,__pairs=error,__tostring=error})\nprint(t[300],t['300'])");
        assertEquals("77\ts\n",output.toString());
    }

    @Test public void changesAcrossPausesAndSystemAliases() {
        vm.breakpoint("code.lua",4,true);
        action=p->{
            int alias=find(p,0,"lib").handle();
            DebugValues.Page system=p.values.page(0,alias,0);
            assertFalse(system.addable());
            assertFalse(system.rows().stream().anyMatch(DebugValues.Row::editable));
            try { p.values.add(alias,false,"test","整数","7"); fail(); }
            catch(IllegalArgumentException expected) {}
            int table=find(p,0,"t").handle();
            DebugValues.Row field=p.values.page(0,table,0).rows().get(0);
            DebugValues.Row local=find(p,0,"v");
            if (p.sequence==1) return OVER;
            assertEquals("1",field.old());
            assertEquals("\"\"",local.old());
            return RUN;
        };
        run("local lib=math\nlocal t={n=1}\nlocal v=''\nv,t.n=2,3\nprint(v,t.n)");
        assertEquals(Arrays.asList(4,5),lines);
    }

    @Test public void invalidPathsAndModesNeverReachProvider() throws Exception {
        try (DebugIo io=new DebugIo((path,mode)->{throw new AssertionError(path);},output::append)) {
            globals.load(io);
            run("for _,p in ipairs({'../x','/sdcard/file','dir1//file','dir1/../file','dir1/./file','dir1/x\\\\y','dir1/\\0x'}) do assert(not io.open(p,'w')) end\nassert(not io.open('dir1/name','r+'))");
        }
    }

    @Override public void log(String message) { output.append(message); }

    @Test public void safeExpressionsNoHooksAndShortCircuit() {
        vm.breakpoint("code.lua",5,true);
        action=p->{
            DebugValues values=p.values;
            assertEquals("true",values.evaluate(0,"t[1].name == 'hi' and a + 2 * 3 == 9").text());
            assertEquals("true",values.evaluate(0,"true or unknown[1]").text());
            assertEquals("nil",values.evaluate(0,"nothing").text());
            assertEquals("true",values.evaluate(0,"(0x20000000000001 & 1) == 1 and 7 // 2 == 3").text());
            for(String bad:new String[]{"a=3","evil()","t.missing","t+1","unknown","true or evil()","(a).x","(".repeat(50)+"1"+")".repeat(50)}) {
                try { values.evaluate(0,bad); fail(bad); } catch(IllegalArgumentException expected) {}
            }
            return RUN;
        };
        run("local a,nothing=3,nil\nlocal calls=0\nlocal function evil() calls=calls+1 end\nlocal t=setmetatable({{name='hi'}},{__index=evil,__add=evil,__tostring=evil})\nprint(calls)");
        assertEquals("0\n",output.toString());
    }

    @Test public void previewApplyUndoAndReadOnlyAliases() {
        vm.breakpoint("code.lua",4,true);
        action=p->{
            DebugValues v=p.values;
            DebugValues.Preview preview=v.preview(0,"item.k = x * 10");
            assertEquals("3",v.evaluate(0,"item.k").text());
            v.applyPreview(preview.id());
            assertEquals("20",v.evaluate(0,"item.k").text());
            v.undo();
            assertEquals("3",v.evaluate(0,"item.k").text());
            assertTrue(v.report().contains("撤销"));
            try { v.applyPreview(preview.id()); fail(); } catch(IllegalArgumentException expected) {}
            try { v.preview(0,"lib.pi = 1"); fail(); } catch(IllegalArgumentException expected) {}
            return RUN;
        };
        run("local x=2\nlocal item={k=3}\nlocal lib=math\nprint(item.k)");
        assertEquals("3\n",output.toString());
    }

    @Test public void combinedRuleCountersAndTemporaryLog() {
        DebugRule r=new DebugRule("code.lua",2);
        r.count=DebugRule.Count.EVERY;
        r.nth=2;
        r.condition="i>2";
        r.once=true;
        r.log="value {i*2}";
        vm.rule(r);
        action=p->RUN;
        run("for i=1,9 do\n local k=i\nend");
        assertEquals(4,r.visits);
        assertEquals(1,r.hits);
        assertTrue(r.removed);
        assertEquals(Collections.singletonList(2),lines);
        assertEquals("[code.lua:2] value 8\n",output.toString());
    }

    @Test public void badConditionSuspendsOnceAndLogOnlyDoesNotPause() {
        DebugRule r=new DebugRule("code.lua",2);
        r.condition="wrong()";
        vm.rule(r);
        DebugRule log=new DebugRule("code.lua",3);
        log.pause=false;
        log.log="i={i}";
        vm.rule(log);
        action=p->{assertTrue(p.reason.contains("求值失败"));return RUN;};
        run("for i=1,3 do\n local k=i\n print(k)\nend");
        assertTrue(r.invalid);
        assertEquals(3,log.hits);
        assertEquals(1,lines.size());
    }

    @Test public void functionEntryAndRunToCursor() {
        DebugRule f=new DebugRule("code.lua",1);
        f.function=true;
        f.ordinal=1;
        vm.rule(f);
        action=p->{
            if(p.sequence==1) vm.cursor("code.lua",6);
            return RUN;
        };
        run("local function f(n)\n if n>0 then return f(n-1) end\n return n\nend\nlocal x=f(2)\nprint(x)");
        assertEquals(Arrays.asList(2,2,2,6),lines);
    }

    @Test public void cursorDoesNotRemovePermanentPoint() {
        vm.breakpoint("code.lua",2,true);
        vm.cursor("code.lua",2);
        action=p->{assertEquals(p.sequence==1,p.reason.contains("光标"));return RUN;};
        run("for i=1,2 do\n print(i)\nend");
        assertEquals(Arrays.asList(2,2),lines);
    }

    @Test public void exceptionPolicyPreservesProtection() {
        vm.exceptionPolicy=2;
        vm.include="wanted";
        vm.exclude="ignore";
        action=p->{assertTrue(p.reason.contains("异常抛出"));return RUN;};
        run("local function f() error('wanted') end\nprint(pcall(f))\nprint(xpcall(f,function() return 'handled' end))\npcall(function() error('wanted ignore') end)");
        assertEquals(2,lines.size());
        assertTrue(output.toString().contains("handled"));
    }

    @Test public void probeStopsForSameLineAndSameValueWrite() {
        vm.breakpoint("code.lua",2,true);
        action=p->{
            if(p.sequence==1) {
                p.probe(0,"x",DebugProbe.Mode.WRITE,"");
                p.probe(0,"t.k",DebugProbe.Mode.INSTRUCTION,"");
            }
            return RUN;
        };
        run("local x,t=0,{k=5}\nx=0; t.k=8; t.k=5\nprint(x,t.k)");
        assertEquals(lines.toString(),4,lines.size());
        assertEquals("0\t5\n",output.toString());
    }

    @Test public void dataProbeExpiresWhileSlotIsReused() {
        vm.breakpoint("code.lua",3,true);
        action=p->{
            if(p.sequence==1) p.probe(0,"value",DebugProbe.Mode.ABOVE,"3");
            return RUN;
        };
        run("do\n local value=1\n value=4\n print(value)\nend\nlocal value=5\nprint(value)");
        assertEquals(Arrays.asList(3,4),lines);
        assertTrue(output.toString().contains("离开作用域"));
    }

    @Test public void linesRelocateOnlyWithUniqueEvidence() {
        DebugAnchor base=new DebugAnchor("local n=0\nprint(n)\nreturn n");
        String[] anchor=base.capture(2);
        assertEquals(2,base.resolve(2,anchor));
        assertEquals(3,new DebugAnchor("-- comment\nlocal n=0\nprint(n)\nreturn n").resolve(2,anchor));
        assertEquals(1,new DebugAnchor("print(n)\nreturn n").resolve(2,anchor));
        assertEquals(0,new DebugAnchor("print(n)\nprint(n)").resolve(2,anchor));
        assertEquals(0,new DebugAnchor("print('changed')").resolve(2,anchor));
        assertEquals(2,new DebugAnchor("local n=0\nprint(n)\nreturn n\nprint(n)").resolve(2,anchor));
    }

    @Test public void exactAndFromCountAndExpressionBoundaries() {
        DebugRule exact=new DebugRule("code.lua",2),from=new DebugRule("code.lua",3);
        exact.nth=from.nth=3;
        exact.count=DebugRule.Count.EXACT;
        from.count=DebugRule.Count.FROM;
        vm.rule(exact);vm.rule(from);
        action=p->{
            assertEquals("9007199254740994",p.values.evaluate(0,"0x20000000000001 + 1").text());
            assertEquals("true",p.values.evaluate(0,"0x20000000000001 > 0x20000000000000").text());
            return RUN;
        };
        run("for i=1,5 do\n local n=i\n print(n)\nend");
        assertEquals(5,exact.visits);
        assertEquals(1,exact.hits);
        assertEquals(3,from.hits);
        assertEquals(Arrays.asList(2,3,3,3),lines);
    }

    @Test public void consolePreviewCannotBeReplayed() {
        vm.breakpoint("code.lua",2,true);
        action=p->{
            int first=p.values.preview(0,"x=5").id();
            int second=p.values.preview(0,"x=6").id();
            try {p.values.applyPreview(first);fail();} catch(IllegalArgumentException expected) {}
            p.values.applyPreview(second);
            return RUN;
        };
        run("local x=1\nprint(x)");
        assertEquals("6\n",output.toString());
    }

    @Test public void directTableGlobalAndClosureWrites() {
        vm.breakpoint("code.lua",5,true);
        action=p->{
            if(p.sequence==1) {
                p.probe(0,"t.x",DebugProbe.Mode.WRITE,"");
                p.probe(0,"up",DebugProbe.Mode.WRITE,"");
                p.probe(0,"count",DebugProbe.Mode.WRITE,"");
            }
            return RUN;
        };
        run("local t={x=1}\nlocal up=1\ncount=1\nlocal function f()\n t.x=2\n up=2\n count=2\n print(t.x,up,count)\nend\nf()");
        assertEquals(Arrays.asList(5,6,7,8),lines);
    }

    @Test public void anonymousFunctionOrdinalAndMinimalRecursion() {
        DebugRule rule=new DebugRule("code.lua",1);
        rule.function=true;
        rule.ordinal=2;
        vm.rule(rule);
        action=p->{assertEquals("2",find(p,0,"n").text());return RUN;};
        run("local a,b=function(n) return n end,function(n) return n+1 end\nprint(a(1),b(2))");
        assertEquals(Collections.singletonList(1),lines);
        assertEquals("1\t3\n",output.toString());
    }

    @Test public void muteCoversExceptionsAndProbesUntilResumed() {
        vm.breakpoint("code.lua",2,true);
        vm.breakpoint("code.lua",3,true);
        vm.exceptionPolicy=2;
        action=p->{
            if(p.sequence==1) {
                p.probe(0,"x",DebugProbe.Mode.CHANGE,"");
                vm.muted=true;
                vm.cursor("code.lua",4);
            } else if(p.sequence==2) {
                assertEquals("到达光标",p.reason);
                vm.muted=false;
            } else assertTrue(p.reason.contains("2 → 3"));
            return RUN;
        };
        run("local x=1\nx=2\npcall(function() error('caught') end)\nx=3\nprint(x)");
        assertEquals(Arrays.asList(2,4,5),lines);
    }

    @Test public void functionPointCatchesEmptyBodyWithoutPhantomLineStep() {
        DebugRule rule=new DebugRule("code.lua",1);
        rule.function=true;
        vm.rule(rule);
        action=p->{assertEquals("函数断点",p.reason);return RUN;};
        run("local function empty() end\nempty()");
        assertEquals(Collections.singletonList(1),lines);
    }

}
