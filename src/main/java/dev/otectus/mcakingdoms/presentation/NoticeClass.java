package dev.otectus.mcakingdoms.presentation;

/**
 * Notice classes for Living Realms and governance messaging (SPEC-04 / LR-02).
 * {@link #LEGAL} notices (tax bills, fines, warrants, detention, autopay failures)
 * are always delivered directly and cannot be suppressed by decorative ambient filters.
 */
public enum NoticeClass {
    LEGAL,
    POLITICAL,
    AMBIENT
}
