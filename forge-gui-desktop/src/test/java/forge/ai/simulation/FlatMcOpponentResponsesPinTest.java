package forge.ai.simulation;

import static org.testng.Assert.assertEquals;
import static org.testng.Assert.assertFalse;
import static org.testng.Assert.assertNotNull;

import java.io.FileInputStream;
import java.io.InputStream;
import java.util.List;
import java.util.Properties;

import org.testng.annotations.Test;

import forge.ai.AiProfileUtil;
import forge.ai.AiProps;
import forge.localinstance.properties.ForgeConstants;

/**
 * The operator's pin of 2026-11-29 (merge plan section 1.5, Q1): upstream #13087 (merged 2026-11-29) lets the other
 * players answer inside a Flat MC rollout, FLAT_MC_OPPONENT_RESPONSES, true in its code default (AiProps) and in
 * Cautious, Experimental and Reckless. Every shipped profile is one a seat can name, and every one runs Flat MC, so
 * every one says false itself, and the search's configuration a seat on it builds has responses off.
 */
public class FlatMcOpponentResponsesPinTest extends FlatMcTestBase {
    private static final List<String> SHIPPED = List.of("Default", "Hard", "Hardest", "Cautious", "Experimental",
            "Reckless");

    @Test
    public void everyShippedProfileFileSaysFalse() throws Exception {
        for (final String profile : SHIPPED) {
            final Properties p = new Properties();
            try (InputStream in = new FileInputStream(ForgeConstants.AI_PROFILE_DIR + profile + ".ai")) {
                p.load(in);
            }
            assertNotNull(p.getProperty(AiProps.FLAT_MC_OPPONENT_RESPONSES.name()),
                    profile + ".ai must name the key itself, or it falls back to the code default (true)");
            assertEquals(p.getProperty(AiProps.FLAT_MC_OPPONENT_RESPONSES.name()).trim(), "false", profile);
        }
    }

    @Test
    public void everyLoadedProfileTurnsResponsesOff() {
        setUpGame();
        final List<String> loaded = AiProfileUtil.getAvailableProfiles();
        assertEquals(loaded.size(), SHIPPED.size(), "the shipped profiles: " + loaded);
        for (final String profile : loaded) {
            profile(profile);
            assertFalse(brain().getBoolProperty(AiProps.FLAT_MC_OPPONENT_RESPONSES), profile);
            assertFalse(FlatMonteCarloPicker.Config.fromProfile(brain(), ai).opponentResponses, profile);
        }
    }
}
