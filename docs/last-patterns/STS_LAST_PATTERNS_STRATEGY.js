
/*
 * ============================================================
 * STS AVIATOR PREDICTOR
 * MODULE: LAST PATTERNS STRATEGY ENGINE
 * VERSION: 1.0
 * ENGINE: STS RNGV12 COMPATIBLE
 * ============================================================
 *
 * BLUE   = 1.00x - 1.99x
 * PURPLE = 2.00x - 9.99x
 * PINK   = 10.00x+
 *
 * TARGET HISTORICAL PATTERN:
 *
 * 2 BLUE
 * 1 PURPLE
 * 3 BLUE
 * 2 PURPLE
 * 3 BLUE
 *
 * FOLLOW-UP:
 * 4 consecutive BLUE results.
 *
 * IMPORTANT:
 * Historical patterns are observations, not reliable
 * predictions of future crash outcomes.
 */

const STS_LAST_PATTERNS_STRATEGY = {

    ENGINE_NAME: "STS LAST PATTERNS STRATEGY",
    VERSION: "1.0.1",

    CONFIG: {
        HISTORY_LIMIT: 40,

        BLUE_MIN: 1.00,
        BLUE_MAX: 1.99,

        PURPLE_MIN: 2.00,
        PURPLE_MAX: 9.99,

        PINK_MIN: 10.00,

        REQUIRED_FOLLOWUP_BLUE: 4
    },

    TARGET_PATTERN: [
        { type: "BLUE", count: 2 },
        { type: "PURPLE", count: 1 },
        { type: "BLUE", count: 3 },
        { type: "PURPLE", count: 2 },
        { type: "BLUE", count: 3 }
    ],

    // --------------------------------
    // 1. MULTIPLIER CLASSIFICATION
    // --------------------------------

    classify(multiplier) {

        const value = Number(multiplier);

        if (!Number.isFinite(value) || value < 1) {
            return "INVALID";
        }

        if (value < 2) return "BLUE";

        if (value < 10) return "PURPLE";

        return "PINK";
    },

    // --------------------------------
    // 2. CONVERT HISTORY INTO GROUPS
    // --------------------------------

    buildGroups(history) {

        const recent = history.slice(
            -this.CONFIG.HISTORY_LIMIT
        );

        const groups = [];

        recent.forEach(item => {

            const multiplier =
                typeof item === "object" && item !== null
                    ? item.multiplier
                    : item;

            const type = this.classify(multiplier);

            if (type === "INVALID") return;

            const last = groups[groups.length - 1];

            if (last && last.type === type) {

                last.count++;

            } else {

                groups.push({
                    type,
                    count: 1
                });

            }

        });

        return groups;
    },

    // --------------------------------
    // 3. DETECT TARGET PATTERN
    // --------------------------------

    detectTargetPattern(groups) {

        const pattern = this.TARGET_PATTERN;

        for (
            let i = 0;
            i <= groups.length - pattern.length;
            i++
        ) {

            const matched = pattern.every(
                (target, index) => {

                    const actual = groups[i + index];

                    // FIX v1.0.1: consecutive same-colour rounds merge into one group,
                    // so the final "3 BLUE" group is matched as "3 or more" (the
                    // four follow-up Blue results extend that same Blue run).
                    const isLast = index === pattern.length - 1;
                    return (
                        actual.type === target.type &&
                        (isLast
                            ? actual.count >= target.count
                            : actual.count === target.count)
                    );

                }
            );

            if (matched) {

                return {
                    detected: true,
                    startIndex: i,
                    endIndex: i + pattern.length - 1
                };

            }

        }

        return {
            detected: false,
            startIndex: -1,
            endIndex: -1
        };
    },

    // --------------------------------
    // 4. DETECT FOUR FOLLOWING BLUES
    // --------------------------------

    detectFourBlue(groups, pattern) {

        if (!pattern.detected) return false;

        // FIX v1.0.1: the follow-up Blues belong to the same Blue run as the
        // pattern's final "3 BLUE" group, so the run must reach 3 + 4 = 7.
        const last = this.TARGET_PATTERN[this.TARGET_PATTERN.length - 1];
        const run = groups[pattern.endIndex];

        return Boolean(
            run &&
            run.type === "BLUE" &&
            run.count >=
                last.count + this.CONFIG.REQUIRED_FOLLOWUP_BLUE
        );
    },

    // --------------------------------
    // 5. DETECT CURRENT BLUE STREAK
    // --------------------------------

    detectCurrentBlueStreak(groups) {

        const last = groups[groups.length - 1];

        if (!last || last.type !== "BLUE") {
            return 0;
        }

        return last.count;
    },

    // --------------------------------
    // 6. GENERATE STRATEGY STATUS
    // --------------------------------

    generateStrategy(pattern, fourBlue, streak) {

        if (pattern.detected && fourBlue) {

            return {
                level: "HIGH_CAUTION",
                code: "STS_PATTERN_04",
                warning: true,

                message:
                    "Target historical sequence detected, followed by four or more consecutive Blue results. Exercise caution."
            };

        }

        if (pattern.detected) {

            return {
                level: "PATTERN_WATCH",
                code: "STS_PATTERN_01",
                warning: true,

                message:
                    "Target historical sequence detected. Continue monitoring."
            };

        }

        if (streak >= 4) {

            return {
                level: "BLUE_STREAK_WATCH",
                code: "STS_BLUE_04",
                warning: true,

                message:
                    "Four or more consecutive Blue results detected. Monitor the history."
            };

        }

        return {
            level: "NORMAL",
            code: "STS_NORMAL",
            warning: false,

            message:
                "No specified warning pattern detected."
        };
    },

    // --------------------------------
    // 7. MAIN ANALYSIS FUNCTION
    // --------------------------------

    analyze(history) {

        if (!Array.isArray(history)) {

            return {
                success: false,
                status: "INVALID_HISTORY"
            };

        }

        const groups = this.buildGroups(history);

        if (groups.length === 0) {

            return {
                success: false,
                status: "NO_VALID_RESULTS"
            };

        }

        const pattern =
            this.detectTargetPattern(groups);

        const fourBlue =
            this.detectFourBlue(groups, pattern);

        const blueStreak =
            this.detectCurrentBlueStreak(groups);

        const strategy =
            this.generateStrategy(
                pattern,
                fourBlue,
                blueStreak
            );

        return {

            success: true,

            engine: this.ENGINE_NAME,
            version: this.VERSION,

            patternDetected: pattern.detected,

            fourBlueDetected: fourBlue,

            currentBlueStreak: blueStreak,

            strategy,

            historyGroups: groups,

            analyzedRounds: history.length,

            timestamp: new Date().toISOString()

        };
    }
};


/*
 * ============================================================
 * 8. EXAMPLE USAGE
 * ============================================================
 */

const STS_RECENT_HISTORY = [

    1.45, 1.82,

    2.45,

    1.32, 1.76, 1.91,

    2.15, 3.40,

    1.21, 1.55, 1.88,

    1.40, 1.62, 1.73, 1.95

];

const STS_PATTERN_RESULT =
    STS_LAST_PATTERNS_STRATEGY.analyze(
        STS_RECENT_HISTORY
    );

console.log(
    "STS LAST PATTERNS ANALYSIS:",
    STS_PATTERN_RESULT
);


/*
 * ============================================================
 * 9. INTEGRATION CALLBACK
 * ============================================================
 *
 * Connect this callback to the existing History UI,
 * Signal Queue and Radar warning display.
 */

function STS_UpdatePatternWarning(history) {

    const result =
        STS_LAST_PATTERNS_STRATEGY.analyze(history);

    if (!result.success) return result;

    if (result.strategy.warning) {

        console.warn(
            "[STS PATTERN WARNING]",
            result.strategy.message
        );

        // Optional existing application callbacks:
        if (typeof addLog === "function") {
            addLog(result.strategy.message);
        }

    }

    return result;
}

/*
 * END OF STS LAST PATTERNS STRATEGY ENGINE
 * Does not modify RNGV12 prediction calculations.
 */
