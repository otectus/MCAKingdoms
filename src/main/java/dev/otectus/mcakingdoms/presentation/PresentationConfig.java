package dev.otectus.mcakingdoms.presentation;

import net.minecraftforge.common.ForgeConfigSpec;

public final class PresentationConfig {
    public static final ForgeConfigSpec SPEC;
    public static final ForgeConfigSpec.BooleanValue SHOW_SETTLEMENT_OVERLAY;
    public static final ForgeConfigSpec.BooleanValue FIRST_VISIT_ONLY;
    public static final ForgeConfigSpec.BooleanValue KINGDOM_BORDERS_ONLY;
    public static final ForgeConfigSpec.IntValue OVERLAY_DURATION_TICKS;
    public static final ForgeConfigSpec.IntValue OVERLAY_Y;
    public static final ForgeConfigSpec.BooleanValue SHOW_INTRO;
    public static final ForgeConfigSpec.EnumValue<TasksStart> TASKS_START;
    public static final ForgeConfigSpec.BooleanValue REDUCED_MOTION;
    public static final ForgeConfigSpec.EnumValue<Notices> POLITICAL_NOTICES;
    public static final ForgeConfigSpec.BooleanValue OFFICE_BADGES;
    public static final ForgeConfigSpec.IntValue OFFICE_BADGE_DISTANCE;
    public static final ForgeConfigSpec.EnumValue<StewardGuidance> STEWARD_GUIDANCE;
    public static final ForgeConfigSpec.BooleanValue FIELD_HUD_QUIET;
    public static final ForgeConfigSpec.BooleanValue REALMS_AMBIENT_NOTICES;
    public static final ForgeConfigSpec.EnumValue<NoticeThrottler.Importance> MINIMUM_IMPORTANCE;

    /** How committed political moments are shown (A02): not at all (the default), as a chat line, or also as a banner. */
    public enum Notices { OFF, CHAT, BANNER }

    /** What the Kingdom Tasks key opens first. */
    public enum TasksStart { START, ALL_TASKS }

    /** Default Steward guidance preference shown in Settings (S1). */
    public enum StewardGuidance { IN_PERSON, LETTERS_ONLY, QUIET }

    static {
        ForgeConfigSpec.Builder builder = new ForgeConfigSpec.Builder();
        builder.push("entryOverlay");
        SHOW_SETTLEMENT_OVERLAY = builder
                .comment("Show a localized title when entering a recognized settlement. Set to false to never show it.")
                .define("enabled", true);
        FIRST_VISIT_ONLY = builder
                .comment("Show the title only the first time you enter each settlement. Set to false to show it on every entry.")
                .define("firstVisitOnly", true);
        KINGDOM_BORDERS_ONLY = builder
                .comment("Show the title only when the settlement belongs to a different kingdom than the last one you entered.",
                        "With firstVisitOnly also on, only a first visit that crosses into a different kingdom shows it.")
                .define("kingdomBordersOnly", false);
        OVERLAY_DURATION_TICKS = builder
                .comment("How long an entry title remains visible, in client ticks.")
                .defineInRange("durationTicks", 80, 20, 400);
        OVERLAY_Y = builder
                .comment("Vertical screen position of the entry title, in pixels from the top.")
                .defineInRange("y", 54, 0, 1000);
        builder.pop();
        builder.push("onboarding");
        SHOW_INTRO = builder
                .comment("Show the short introduction at the top of Kingdom Tasks' start view. Getting started stays available either way.")
                .define("showIntro", true);
        builder.pop();
        builder.push("tasks");
        TASKS_START = builder
                .comment("What the Kingdom Tasks key opens: START shows where you are, suggested next steps and shortcuts;",
                        "ALL_TASKS opens the complete task list directly.")
                .defineEnum("openTo", TasksStart.START);
        builder.pop();
        builder.push("guide");
        REDUCED_MOTION = builder
                .comment("Show the first item of a recipe ingredient that accepts several items, instead of cycling through them every two seconds.")
                .define("reducedMotion", false);
        builder.pop();
        builder.push("politics");
        POLITICAL_NOTICES = builder
                .comment("Political notices (foundings, accessions, vacancies and memorials) from the server's committed record.",
                        "OFF shows none (the default); CHAT adds one chat line; BANNER adds the chat line and a short banner. No sound plays.")
                .defineEnum("notices", Notices.OFF);
        OFFICE_BADGES = builder
                .comment("Show a small line above public office holders near you naming their office. Names are never changed.")
                .define("officeBadges", true);
        OFFICE_BADGE_DISTANCE = builder
                .comment("How far away, in blocks, office badges are shown.")
                .defineInRange("officeBadgeDistance", 16, 4, 48);
        STEWARD_GUIDANCE = builder
                .comment("How newly committed rulers and regents receive their Steward's briefing: IN_PERSON (default), LETTERS_ONLY, or QUIET.")
                .defineEnum("stewardGuidance", StewardGuidance.IN_PERSON);
        builder.pop();
        builder.push("fieldHud");
        FIELD_HUD_QUIET = builder
                .comment("Hide the compact Field Command HUD plaque while keeping notifications in chat or the War Room.")
                .define("quietMode", false);
        builder.pop();
        builder.push("realms");
        REALMS_AMBIENT_NOTICES = builder
                .comment("Show Living Realms local notices (food shortages, public jobs, alerts) in chat.")
                .define("ambientNotices", true);
        builder.pop();
        builder.push("notices");
        MINIMUM_IMPORTANCE = builder
                .comment("Hide on-screen political and village news below this importance (ROUTINE, NOTABLE, or URGENT). Legal notices such as bills, warrants, elections and pending answers always appear, and the Journal keeps everything.")
                .defineEnum("minimumImportance", NoticeThrottler.Importance.ROUTINE);
        builder.pop();
        SPEC = builder.build();
    }

    private PresentationConfig() {
    }
}
