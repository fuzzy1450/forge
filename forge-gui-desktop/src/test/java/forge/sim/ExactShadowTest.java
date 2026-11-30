package forge.sim;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;

import org.testng.Assert;
import org.testng.annotations.AfterMethod;
import org.testng.annotations.Test;

import forge.util.ExactShadow;
import forge.util.SimScope;

/** The exact round's shadow harness (speedup plan 2026-11-29, Task 2.0): the checks, the off switch, the per-game
 *  tally on a scope and the process-wide fallback, and the line finish writes. The suite runs with no
 *  {@code forge.exact.*} property set, so {@link ExactShadow#ON} is false here and every memo site would skip the
 *  shadow; the checks themselves are called directly. */
public class ExactShadowTest {

    @AfterMethod
    public void unbind() {
        if (SimScope.current() != null) {
            SimScope.exit();
        }
        System.clearProperty("forge.exact.shadow.out");
    }

    @Test
    public void shadowIsOffWithThePropertyUnset() {
        Assert.assertNull(System.getProperty("forge.exact.shadow"), "the suite must run with the shadow unset");
        Assert.assertFalse(ExactShadow.ON, "ON is false with the property unset, so no site reaches hit or same");
        for (int item = 0; item < ExactShadow.ITEMS; item++) {
            Assert.assertFalse(ExactShadow.off(item), "no item is off with forge.exact.off unset: " + item);
        }
    }

    @Test
    public void itemIdsAndNames() {
        Assert.assertEquals(ExactShadow.ITEMS, 7);
        int[] ids = {ExactShadow.B1, ExactShadow.B2, ExactShadow.L1, ExactShadow.L2, ExactShadow.T1, ExactShadow.T9,
                ExactShadow.T2A};
        String[] names = {"B1", "B2", "L1", "L2", "T1", "T9", "T2A"};
        for (int i = 0; i < ids.length; i++) {
            Assert.assertEquals(ids[i], i);
            Assert.assertEquals(ExactShadow.name(i), names[i]);
        }
    }

    @Test
    public void offListParses() {
        int mask = ExactShadow.parseOff("B1,L2");
        Assert.assertEquals(mask, (1 << ExactShadow.B1) | (1 << ExactShadow.L2));
        Assert.assertEquals(ExactShadow.parseOff(" t2a , T9 "), (1 << ExactShadow.T2A) | (1 << ExactShadow.T9));
        Assert.assertEquals(ExactShadow.parseOff(null), 0);
        Assert.assertEquals(ExactShadow.parseOff(""), 0);
        Assert.assertEquals(ExactShadow.parseOff("B1,,"), 1 << ExactShadow.B1);
    }

    @Test(expectedExceptions = IllegalArgumentException.class)
    public void offListRefusesAnUnknownItem() {
        ExactShadow.parseOff("B1,B3");
    }

    @Test
    public void equalValuesPass() {
        ExactShadow.same(ExactShadow.B1, "a", new String("a"));
        ExactShadow.same(ExactShadow.B1, null, null);
        ExactShadow.same(ExactShadow.L1, 5L, 5L);
        ExactShadow.same(ExactShadow.L1, 5, 5);                  // ints widen to the long overload
        ExactShadow.same(ExactShadow.T1, true, true);
        Object o = new Object();
        ExactShadow.sameIdentity(ExactShadow.T9, o, o);
        ExactShadow.sameIdentity(ExactShadow.T9, null, null);
        ExactShadow.sameOrder(ExactShadow.B2, List.of(o, "x"), Arrays.asList(o, "x"));
        ExactShadow.sameOrder(ExactShadow.B2, List.of(), List.of());
        ExactShadow.sameOrder(ExactShadow.B2, null, null);
    }

    private static ExactShadow.Mismatch expectMismatch(Runnable r) {
        try {
            r.run();
        } catch (ExactShadow.Mismatch m) {
            return m;
        }
        Assert.fail("no Mismatch thrown");
        return null;
    }

    @Test
    public void unequalValuesThrowNamingTheItem() {
        ExactShadow.Mismatch m = expectMismatch(() -> ExactShadow.same(ExactShadow.L2, "memo", "fresh"));
        Assert.assertEquals(m.item(), ExactShadow.L2);
        Assert.assertTrue(m.getMessage().contains("L2"), m.getMessage());
        Assert.assertTrue(m.getMessage().contains("memo") && m.getMessage().contains("fresh"), m.getMessage());
        Assert.assertTrue(m instanceof Error, "a Mismatch is an Error, so catch (Exception) sites cannot swallow it");

        Assert.assertEquals(expectMismatch(() -> ExactShadow.same(ExactShadow.B1, 3L, 4L)).item(), ExactShadow.B1);
        Assert.assertEquals(expectMismatch(() -> ExactShadow.same(ExactShadow.T1, true, false)).item(), ExactShadow.T1);
        Assert.assertEquals(expectMismatch(() -> ExactShadow.same(ExactShadow.T1, null, "x")).item(), ExactShadow.T1);
    }

    @Test
    public void identityAndOrderAreByReference() {
        String a = new String("same");
        String b = new String("same");
        Assert.assertEquals(expectMismatch(() -> ExactShadow.sameIdentity(ExactShadow.T9, a, b)).item(), ExactShadow.T9);
        expectMismatch(() -> ExactShadow.sameOrder(ExactShadow.B2, List.of(a), List.of(b)));     // equal, not identical
        expectMismatch(() -> ExactShadow.sameOrder(ExactShadow.B2, List.of(a, b), List.of(b, a)));  // order
        expectMismatch(() -> ExactShadow.sameOrder(ExactShadow.B2, List.of(a), List.of(a, b)));     // length
        expectMismatch(() -> ExactShadow.sameOrder(ExactShadow.B2, List.of(a, b), List.of(a)));
        expectMismatch(() -> ExactShadow.sameOrder(ExactShadow.B2, null, List.of()));
    }

    @Test
    public void longTextIsCut() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < 1000; i++) {
            sb.append('x');
        }
        ExactShadow.Mismatch m = expectMismatch(() -> ExactShadow.same(ExactShadow.B1, sb.toString(), "y"));
        Assert.assertTrue(m.getMessage().length() < 2 * ExactShadow.TEXT_CHARS + 100, "message length "
                + m.getMessage().length());
    }

    @Test
    public void unboundCountsGoToTheFallback() {
        Assert.assertNull(SimScope.current());
        long before = ExactShadow.hits(ExactShadow.T2A);
        ExactShadow.hit(ExactShadow.T2A);
        ExactShadow.hit(ExactShadow.T2A);
        Assert.assertEquals(ExactShadow.hits(ExactShadow.T2A), before + 2);
    }

    /** Runs body on a fresh thread bound to scope, as a game thread is. */
    private static void under(SimScope scope, boolean attach, Runnable body) throws Exception {
        AtomicReference<Throwable> failed = new AtomicReference<>();
        Thread t = new Thread(() -> {
            SimScope.enter(scope);
            try {
                if (attach) {
                    ExactShadow.attach(scope);
                }
                body.run();
            } catch (Throwable e) {
                failed.set(e);
            } finally {
                SimScope.exit();
            }
        }, "Game-sim-exactshadow-test");
        t.start();
        t.join();
        if (failed.get() != null) {
            throw new AssertionError(failed.get());
        }
    }

    @Test
    public void anAttachedScopeCountsItsOwnGame() throws Exception {
        long fallbackBefore = ExactShadow.hits(ExactShadow.B1);
        SimScope scope = new SimScope(42L);
        under(scope, true, () -> {
            Assert.assertEquals(ExactShadow.hits(ExactShadow.B1), 0L);
            ExactShadow.hit(ExactShadow.B1);
            ExactShadow.hit(ExactShadow.B1);
            ExactShadow.hit(ExactShadow.L1);
            Assert.assertEquals(ExactShadow.hits(ExactShadow.B1), 2L);
            Assert.assertEquals(ExactShadow.hits(ExactShadow.L1), 1L);
            Assert.assertEquals(ExactShadow.mismatches(), 0L);
        });
        Assert.assertEquals(ExactShadow.hits(ExactShadow.B1), fallbackBefore, "the fallback saw none of the game's hits");
        SimScope other = new SimScope(43L);
        under(other, true, () -> Assert.assertEquals(ExactShadow.hits(ExactShadow.B1), 0L, "a second game starts at 0"));
    }

    @Test
    public void finishWritesOneLineAGame() throws Exception {
        Path out = Files.createTempFile("exact-shadow", ".jsonl");
        try {
            System.setProperty("forge.exact.shadow.out", out.toString());
            under(new SimScope(7L), true, () -> {
                ExactShadow.hit(ExactShadow.L2);
                ExactShadow.hit(ExactShadow.L2);
                ExactShadow.hit(ExactShadow.T9);
                expectMismatch(() -> ExactShadow.same(ExactShadow.T9, "a\"b", "c\\d"));
                Assert.assertEquals(ExactShadow.mismatches(), 1L);
                ExactShadow.finish(7L, "seat\"0.dck");
            });
            under(new SimScope(8L), true, () -> ExactShadow.finish(8L, "s0.dck"));
            under(new SimScope(9L), false, () -> ExactShadow.finish(9L, "unattached.dck"));    // writes nothing
            List<String> lines = Files.readAllLines(out, StandardCharsets.UTF_8);
            Assert.assertEquals(lines.size(), 2, String.valueOf(lines));
            String first = lines.get(0);
            Assert.assertTrue(first.startsWith("{\"seed\":7,\"seat0\":\"seat\\\"0.dck\",\"hits\":{\"B1\":0,\"B2\":0,"
                    + "\"L1\":0,\"L2\":2,\"T1\":0,\"T9\":1,\"T2A\":0},\"mismatch_count\":1,\"mismatches\":[{\"item\":\"T9\","),
                    first);
            Assert.assertTrue(first.contains("\"memo\":\"a\\\"b\"") && first.contains("\"fresh\":\"c\\\\d\""), first);
            Assert.assertTrue(lines.get(1).startsWith("{\"seed\":8,\"seat0\":\"s0.dck\","), lines.get(1));
            Assert.assertTrue(lines.get(1).endsWith("\"mismatch_count\":0,\"mismatches\":[]}"), lines.get(1));
        } finally {
            Files.deleteIfExists(out);
        }
    }

    @Test
    public void finishNeverThrows() throws Exception {
        System.setProperty("forge.exact.shadow.out", "\u0000not a path");
        under(new SimScope(1L), true, () -> ExactShadow.finish(1L, null));
        ExactShadow.finish(2L, "unbound");                                                     // no scope: nothing
    }
}
