package forge.ai;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Properties;
import java.util.TreeSet;

import org.testng.AssertJUnit;
import org.testng.annotations.BeforeClass;
import org.testng.annotations.Test;

import forge.GuiDesktop;
import forge.gui.GuiBase;

import forge.localinstance.properties.ForgeConstants;

/**
 * The AI profiles each have a Flat Monte Carlo section of their own, so that switching the profile is felt when the
 * layer is on: Reckless takes risks and does not hold mana, Cautious weighs risk and keeps mana open, Experimental
 * turns every optional part on. The test reads the .ai files, checks every FLAT_MC_ key is a real property with a value
 * that is in range, and that the profiles are ordered the way their names say (a failure says which key to change).
 */
public class FlatMonteCarloProfilesTest {
    @BeforeClass
    public void setUp() {
        GuiBase.setInterface(new GuiDesktop()); // ForgeConstants needs it
    }

    private static Properties load(final String profile) throws Exception {
        final Properties p = new Properties();
        try (InputStream in = new FileInputStream(ForgeConstants.AI_PROFILE_DIR + profile + ".ai")) {
            p.load(in);
        }
        return p;
    }

    private static int num(final Properties p, final String profile, final String key) {
        final String v = p.getProperty(key);
        AssertJUnit.assertNotNull(profile + ".ai has no " + key + " (the profile would fall back to the default value)", v);
        return Integer.parseInt(v.trim());
    }

    @Test
    public void everyFlatMcKeyOfTheProfilesIsARealProperty() throws Exception {
        for (final String profile : new String[] { "Default", "Reckless", "Cautious", "Experimental", "Hard", "Hardest" }) {
            final Properties p = load(profile);
            for (final String key : p.stringPropertyNames()) {
                if (key.startsWith("FLAT_MC_")) {
                    try {
                        AiProps.valueOf(key);
                    } catch (final IllegalArgumentException e) {
                        AssertJUnit.fail(profile + ".ai has " + key + ", which is not an AiProps constant");
                    }
                }
            }
        }
    }

    @Test
    public void theThreeProfilesHaveTheirOwnFlatMcSection() throws Exception {
        for (final String profile : new String[] { "Reckless", "Cautious", "Experimental" }) {
            final Properties p = load(profile);
            for (final AiProps prop : AiProps.values()) {
                if (prop.name().startsWith("FLAT_MC_") && !"FLAT_MC_DECK_PLAN".equals(prop.name())
                        && !"FLAT_MC_MULLIGAN".equals(prop.name())) {
                    AssertJUnit.assertNotNull(profile + ".ai should set " + prop.name(), p.getProperty(prop.name()));
                }
            }
        }
    }

    @Test
    public void theProfilesAreOrderedTheWayTheirNamesSay() throws Exception {
        final Properties def = load("Default");
        final Properties reck = load("Reckless");
        final Properties caut = load("Cautious");
        for (final String key : new String[] { "FLAT_MC_RISK_WEIGHT", "FLAT_MC_HOLD_MANA_WEIGHT", "FLAT_MC_HEURISTIC_BONUS",
            "FLAT_MC_OVERRIDE_MAJORITY" }) {
            final int r = num(reck, "Reckless", key);
            final int d = num(def, "Default", key);
            final int c = num(caut, "Cautious", key);
            AssertJUnit.assertTrue(key + ": Reckless " + r + " < Default " + d + " < Cautious " + c + " should hold",
                    r < d && d < c);
        }
        AssertJUnit.assertEquals("Reckless never holds back", "false", reck.getProperty("FLAT_MC_CONSIDER_HOLDING"));
        AssertJUnit.assertEquals("Cautious looks at the reply", true, num(caut, "Cautious", "FLAT_MC_OPPONENT_LOOKAHEAD") > 0);
        AssertJUnit.assertEquals("Cautious answers spells", "true", caut.getProperty("FLAT_MC_REACTIVE"));
        AssertJUnit.assertEquals("Reckless attacks by rollouts", "true", reck.getProperty("FLAT_MC_ATTACK"));
        final Properties exp = load("Experimental");
        AssertJUnit.assertEquals("Experimental discovers broadly", "true", exp.getProperty("FLAT_MC_BROAD_DISCOVERY"));
        AssertJUnit.assertEquals("Experimental compares attacks", "true", exp.getProperty("FLAT_MC_ATTACK"));
    }

    /** The profiles Forge ships in res/ai; a profile added there must be named here, so it is held to the checks. */
    private static final String[] SHIPPED = { "Default", "Reckless", "Cautious", "Experimental", "Hard", "Hardest" };

    /**
     * Upstream's value (AiProps' code default, Card-Forge #13087 and option D) of every search key of
     * FlatMonteCarloPicker.Config.fromProfile. The code defaults stay upstream's; the release moves a key in the shipped
     * profiles only.
     */
    private static final Map<String, String> UPSTREAM_SEARCH = new LinkedHashMap<>();

    /**
     * The release's search settings (MTG_DeckMaker speedup round): the pruning floor is 2, the operator's decision of
     * 2026-11-30 after a paired strength test of 1,150 deals passed, and option D is on (the merge of equal first
     * samples, the clamp stop, and the lead stop of 100 from turn 16), the operator's decision of 2026-12-01 that it
     * goes in if its paired strength test passes, which it did at 2,300 deals. Every shipped profile lists each of
     * these lines, with this value.
     */
    private static final Map<String, String> RELEASE_SEARCH = new LinkedHashMap<>();

    static {
        UPSTREAM_SEARCH.put("FLAT_MC_PRUNE_MIN_SAMPLES", "3");
        UPSTREAM_SEARCH.put("FLAT_MC_WIN_CONFIRM_SAMPLES", "3");
        UPSTREAM_SEARCH.put("FLAT_MC_WIN_STOP_ANY_ROUND", "false");
        UPSTREAM_SEARCH.put("FLAT_MC_MERGE_EQUAL_LINES", "false");
        UPSTREAM_SEARCH.put("FLAT_MC_CLAMP_STOP", "false");
        UPSTREAM_SEARCH.put("FLAT_MC_EARLY_STOP_LEAD", "0");
        UPSTREAM_SEARCH.put("FLAT_MC_EARLY_STOP_FROM_TURN", "0");
        UPSTREAM_SEARCH.put("FLAT_MC_PRUNE_EQUAL_AT_TWO", "false");
        RELEASE_SEARCH.put("FLAT_MC_PRUNE_MIN_SAMPLES", "2");
        RELEASE_SEARCH.put("FLAT_MC_MERGE_EQUAL_LINES", "true");
        RELEASE_SEARCH.put("FLAT_MC_CLAMP_STOP", "true");
        RELEASE_SEARCH.put("FLAT_MC_EARLY_STOP_LEAD", "100");
        RELEASE_SEARCH.put("FLAT_MC_EARLY_STOP_FROM_TURN", "16");
    }

    @Test
    public void theShippedProfilesAreTheOnesNamedHere() {
        final File[] files = new File(ForgeConstants.AI_PROFILE_DIR).listFiles((d, n) -> n.endsWith(".ai"));
        AssertJUnit.assertNotNull("no profile directory at " + ForgeConstants.AI_PROFILE_DIR, files);
        final TreeSet<String> found = new TreeSet<>();
        for (final File f : files) {
            found.add(f.getName().substring(0, f.getName().length() - ".ai".length()));
        }
        AssertJUnit.assertEquals("the .ai files of " + ForgeConstants.AI_PROFILE_DIR
                + " (a new shipped profile must carry the release's search settings and be named in SHIPPED)",
                new TreeSet<>(Arrays.asList(SHIPPED)), found);
    }

    @Test
    public void theSearchKeysCodeDefaultsAreUpstreams() {
        for (final Map.Entry<String, String> e : UPSTREAM_SEARCH.entrySet()) {
            AssertJUnit.assertEquals("AiProps." + e.getKey() + "'s code default must stay upstream's",
                    e.getValue(), AiProps.valueOf(e.getKey()).getDefault());
        }
    }

    /**
     * A profile as the game reads it (AiProfileUtil.loadProfile): every line that is neither empty nor a comment is
     * split at '=', its first part must be an AiProps name exactly (no spaces trimmed), a value is taken only from a
     * line of exactly two parts and is not trimmed, and the last line of a key wins. java.util.Properties trims
     * where the game does not, so "KEY = 2" or "KEY=2 " would pass it and read as upstream's value in a game.
     */
    private static Map<AiProps, String> asTheGameReadsIt(final String profile) throws Exception {
        final Map<AiProps, String> read = new EnumMap<>(AiProps.class);
        for (final String line : Files.readAllLines(Path.of(ForgeConstants.AI_PROFILE_DIR + profile + ".ai"),
                StandardCharsets.UTF_8)) {
            if (line.startsWith("#") || line.isEmpty()) {
                continue;
            }
            final String[] split = line.split("=");
            final AiProps prop = Arrays.stream(AiProps.values()).filter(v -> v.name().equals(split[0])).findFirst()
                    .orElse(null);
            if (prop == null) {
                continue;
            }
            if (split.length == 2) {
                read.put(prop, split[1]);
            } else if (split.length == 1 && line.endsWith("=")) {
                read.put(prop, "");
            }
        }
        return read;
    }

    @Test
    public void everyShippedProfileCarriesTheReleasesSearchSettings() throws Exception {
        for (final String profile : SHIPPED) {
            final Map<AiProps, String> g = asTheGameReadsIt(profile);
            for (final Map.Entry<String, String> e : RELEASE_SEARCH.entrySet()) {
                AssertJUnit.assertEquals(profile + ".ai as the game reads it: " + e.getKey()
                        + " must be the release's value (a missing or misspelt line reads upstream's "
                        + UPSTREAM_SEARCH.get(e.getKey()) + ")", e.getValue(), g.get(AiProps.valueOf(e.getKey())));
            }
            for (final Map.Entry<String, String> e : UPSTREAM_SEARCH.entrySet()) {
                final String v = g.get(AiProps.valueOf(e.getKey()));
                if (!RELEASE_SEARCH.containsKey(e.getKey()) && v != null) {
                    AssertJUnit.assertEquals(profile + ".ai as the game reads it: " + e.getKey()
                            + " is not moved by the release and must stay at upstream's value", e.getValue(), v);
                }
            }
            final Properties p = load(profile);
            for (final Map.Entry<String, String> e : RELEASE_SEARCH.entrySet()) {
                final String v = p.getProperty(e.getKey());
                AssertJUnit.assertNotNull(profile + ".ai must list " + e.getKey() + "=" + e.getValue()
                        + " (the release's search settings; without it the profile reads upstream's "
                        + UPSTREAM_SEARCH.get(e.getKey()) + ")", v);
                AssertJUnit.assertEquals(profile + ".ai: " + e.getKey() + " must be the release's value",
                        e.getValue(), v.trim());
            }
            for (final Map.Entry<String, String> e : UPSTREAM_SEARCH.entrySet()) {
                if (RELEASE_SEARCH.containsKey(e.getKey())) {
                    continue;
                }
                final String v = p.getProperty(e.getKey());
                if (v != null) {
                    AssertJUnit.assertEquals(profile + ".ai: " + e.getKey()
                            + " is not moved by the release and must stay at upstream's value", e.getValue(), v.trim());
                }
            }
        }
    }
}
