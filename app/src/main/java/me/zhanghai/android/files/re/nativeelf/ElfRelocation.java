/*
 * Derived from Darknet (johntezali56/Managermp), licensed under GPL-3.0.
 * Package adapted for OpenManager-Darknet. Preserve the repository license
 * and applicable source notices when redistributing this file.
 */
package me.zhanghai.android.files.re.nativeelf;

/** Immutable description of one ELF REL or RELA relocation entry. */
public final class ElfRelocation {
    public final String sectionName;
    /** Relocation target address (r_offset). */
    public final long offset;
    /** Architecture-specific relocation number (r_info type). */
    public final long type;
    public final String typeName;
    public final int symbolIndex;
    public final String symbolName;
    /** RELA addend; zero for REL entries. */
    public final long addend;
    public final boolean hasAddend;
    /** Section containing the relocation target, or null when unresolved. */
    public final String targetSection;

    public ElfRelocation(String sectionName, long offset, long type,
                         String typeName, int symbolIndex, String symbolName,
                         long addend, boolean hasAddend, String targetSection) {
        this.sectionName = sectionName == null ? "" : sectionName;
        this.offset = offset;
        this.type = type;
        this.typeName = typeName == null ? "" : typeName;
        this.symbolIndex = symbolIndex;
        this.symbolName = symbolName == null ? "" : symbolName;
        this.addend = addend;
        this.hasAddend = hasAddend;
        this.targetSection = targetSection;
    }

    /** True when this relocation supplies a PLT function slot. */
    public boolean isJumpSlot() {
        return typeName.endsWith("_JUMP_SLOT");
    }

    /** True when this relocation supplies a GOT global-data slot. */
    public boolean isGlobalData() {
        return typeName.endsWith("_GLOB_DAT");
    }

    @Override
    public String toString() {
        return sectionName + ": " + typeName + " at 0x"
                + Long.toHexString(offset)
                + (symbolName.isEmpty() ? "" : " " + symbolName)
                + (hasAddend ? " addend=" + addend : "");
    }
}
