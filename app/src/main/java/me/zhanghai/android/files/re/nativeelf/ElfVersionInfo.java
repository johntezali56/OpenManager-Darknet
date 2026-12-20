/*
 * Derived from Darknet (johntezali56/Managermp), licensed under GPL-3.0.
 * Package adapted for OpenManager-Darknet. Preserve the repository license
 * and applicable source notices when redistributing this file.
 */
package me.zhanghai.android.files.re.nativeelf;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Immutable models for GNU ELF symbol-version requirements and definitions. */
public final class ElfVersionInfo {
    private ElfVersionInfo() {}

    /** A version requirement imported from a shared library. */
    public static final class Need {
        public final String library;
        public final List<Aux> versions;

        public Need(String library, List<Aux> versions) {
            this.library = library == null ? "" : library;
            this.versions = versions == null
                    ? Collections.<Aux>emptyList()
                    : Collections.unmodifiableList(new ArrayList<>(versions));
        }

        /** One Vernaux entry describing a required symbol version. */
        public static final class Aux {
            public final int index;
            public final String name;
            /** VER_FLG_BASE (bit 0). */
            public final boolean base;
            /** VER_FLG_WEAK (bit 1). */
            public final boolean weak;

            public Aux(int index, String name, boolean base, boolean weak) {
                this.index = index;
                this.name = name == null ? "" : name;
                this.base = base;
                this.weak = weak;
            }
        }
    }

    /** A version definition exported by the ELF object itself. */
    public static final class Definition {
        public final int index;
        public final String name;
        /** True when the definition carries VER_FLG_BASE. */
        public final boolean base;

        public Definition(int index, String name, boolean base) {
            this.index = index;
            this.name = name == null ? "" : name;
            this.base = base;
        }
    }
}
