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
            assertEquals(1,p.frames.size());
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
}
