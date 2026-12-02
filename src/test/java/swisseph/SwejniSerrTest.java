package swisseph;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The JNI bridge (swe-jni-lib/src/swejni.c, DEFINE_CHAR_SERR / ERR_BUILDER_APPEND_IF_SERR) must
 * treat the StringBuilder as the C API's char *serr: an output buffer the C function starts from
 * and leaves behind. Until 2026-12-02 the bridge started every call from an empty buffer and only
 * appended to the builder, so a builder reused across calls kept stale warnings: swetest -jplhor
 * through JNI printed the JPL Horizons warning of the SE_ECL_NUT call of its header for the next
 * body, which swetest64 (C) does not.
 *
 * Each case below is the behaviour of the C function, read from swisseph-2026:
 * swe_calc() clears serr on entry (sweph.c "*serr = '\0'"), swe_houses_armc_ex2() leaves it alone
 * on success, and an error is written with sprintf(), replacing what was there.
 */
public class SwejniSerrTest {

    static final int SE_ECL_NUT = -1;
    static final int SE_SUN = 0;
    /** between SE_NPLANETS (23) and SE_FICT_OFFSET (40): sweph.c "illegal planet number" */
    static final int ILLEGAL_IPL = 30;
    static final int SEFLG_SWIEPH = 2;
    static final int SEFLG_JPLHOR = 256 * 1024;
    static final double J2000 = 2451545.0;
    static final int ERR = -1;

    @BeforeAll
    static void load() {
        SwephExp.loadSweCurrentLibrary();
        SwephExp.swe_set_ephe_path(System.getProperty("swe.ephe", "ephe"));
    }

    /**
     * The swetest -jplhor case: a builder reused across calls holds the message of the last call
     * only. Without the JPL file every swe_calc() with SEFLG_JPLHOR writes the same warning
     * (plaus_iflag(), sweph.c) unless opening an ephemeris file clears serr in the same call
     * (sweph.c "if (serr != NULL) *serr = '\0'" on open) - that is why swetest64 shows nothing for
     * the first body. So the files are opened first, other dates keep the save area out of it, and
     * the Sun call must leave exactly one copy of the warning (the old bridge left two).
     */
    @Test
    void reusedBuilderHoldsOnlyTheLastCallsMessage() {
        final int iflag = SEFLG_SWIEPH | SEFLG_JPLHOR;
        final double[] x = new double[6];
        final StringBuilder serr = new StringBuilder();
        assertTrue(SwephExp.swe_calc(J2000 - 10, SE_SUN, SEFLG_SWIEPH, x, serr) >= 0, serr::toString);

        SwephExp.swe_calc(J2000 + 10, SE_ECL_NUT, iflag, x, serr);
        final String warning = serr.toString();
        assertTrue(warning.startsWith("JPL Horizons mode"),
                () -> "SE_ECL_NUT with SEFLG_JPLHOR without the JPL file warns, else this case proves nothing: " + warning);

        int retc = SwephExp.swe_calc(J2000 + 10, SE_SUN, iflag, x, serr);
        assertTrue(retc >= 0, serr::toString);
        assertEquals(warning, serr.toString(), "swe_calc() clears serr on entry, then warns once, as in C");

        SwephExp.swe_calc(J2000 + 10, ILLEGAL_IPL, SEFLG_SWIEPH, x, serr);
        retc = SwephExp.swe_calc(J2000 + 11, SE_SUN, iflag, x, serr);
        assertTrue(retc >= 0, serr::toString);
        assertEquals(warning, serr.toString(), "the error of the previous call is gone");
    }

    @Test
    void callThatClearsSerrEmptiesTheBuilder() {
        final StringBuilder serr = new StringBuilder("stale warning");
        final int retc = SwephExp.swe_calc(J2000, SE_SUN, SEFLG_SWIEPH, new double[6], serr);
        assertTrue(retc >= 0, () -> "swe_calc(Sun): " + serr);
        assertEquals("", serr.toString());
    }

    /** sprintf() in C: the message replaces what the builder held, it is not appended to it. */
    @Test
    void errorReplacesStaleContents() {
        final StringBuilder serr = new StringBuilder("stale warning");
        final int retc = SwephExp.swe_calc(J2000, ILLEGAL_IPL, SEFLG_SWIEPH, new double[6], serr);
        assertEquals(ERR, retc);
        assertEquals("illegal planet number " + ILLEGAL_IPL + ".", serr.toString());
    }

    /** A call that never writes serr leaves the builder exactly as it was - even non-ASCII text and
     *  text longer than the C buffer (AS_MAXCH = 256), which the bridge must not round-trip. */
    @Test
    void callThatLeavesSerrAloneKeepsTheBuilder() {
        final String[] kept = {"попередження, яке лишається", new String(new char[1000]).replace('\0', 'x')};
        for (final String s : kept) {
            final StringBuilder serr = new StringBuilder(s);
            final int retc = SwephExp.swe_houses_armc_ex2(100.0, 50.0, 23.44, 'P',
                    new double[37], new double[10], new double[37], new double[10], serr);
            assertEquals(0, retc, () -> "swe_houses_armc_ex2(Placidus): " + serr);
            assertEquals(s, serr.toString());
        }
    }

    /** NULL serr, as C allows: no crash, the result is computed. */
    @Test
    void nullBuilderIsAllowed() {
        final double[] x = new double[6];
        assertTrue(SwephExp.swe_calc(J2000, SE_SUN, SEFLG_SWIEPH, x, null) >= 0);
        assertTrue(x[0] > 279 && x[0] < 281, "Sun at J2000 is near 280 degrees: " + x[0]);
        assertEquals(ERR, SwephExp.swe_calc(J2000, ILLEGAL_IPL, SEFLG_SWIEPH, x, null));
    }
}
