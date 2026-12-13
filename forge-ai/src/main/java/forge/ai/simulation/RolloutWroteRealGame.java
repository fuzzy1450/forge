package forge.ai.simulation;

/**
 * A rollout wrote the real game it was copied from (MTG_DeckMaker's tools/combo-ai/flat-mc/SPEC.md, sections 4.5 and
 * 4.6): {@link RealGameSnapshot#requireSame} found fields it reads changed across the rollout, and its message lists
 * them. Or it was about to: {@link FlatMcGame#checkResolution} found something of the real game in what resolves next,
 * and its message names both. Or a check itself failed, and it says with what and where, for the real game is then
 * unchecked. An Error, so that no {@code catch (RuntimeException)} on its way up reads it as a failed line: the game
 * ends as an Error, loud and counted.
 */
public final class RolloutWroteRealGame extends Error {
    private static final long serialVersionUID = 1L;

    RolloutWroteRealGame(final String message) {
        super(message);
    }

    RolloutWroteRealGame(final String message, final Throwable cause) {
        super(message, cause);
    }
}
