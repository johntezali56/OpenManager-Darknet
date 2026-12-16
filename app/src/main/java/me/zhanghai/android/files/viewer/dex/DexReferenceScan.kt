/*
 * Copyright (c) 2026 OpenManager
 * All Rights Reserved.
 */

package me.zhanghai.android.files.viewer.dex

import com.android.tools.smali.dexlib2.iface.Annotation
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference
import com.android.tools.smali.dexlib2.iface.reference.MethodReference
import com.android.tools.smali.dexlib2.iface.reference.Reference
import com.android.tools.smali.dexlib2.iface.reference.StringReference
import com.android.tools.smali.dexlib2.iface.reference.TypeReference
import com.android.tools.smali.dexlib2.iface.value.AnnotationEncodedValue
import com.android.tools.smali.dexlib2.iface.value.ArrayEncodedValue
import com.android.tools.smali.dexlib2.iface.value.EncodedValue
import com.android.tools.smali.dexlib2.iface.value.FieldEncodedValue
import com.android.tools.smali.dexlib2.iface.value.MethodEncodedValue
import com.android.tools.smali.dexlib2.iface.value.StringEncodedValue
import com.android.tools.smali.dexlib2.iface.value.TypeEncodedValue

/**
 * Whether a class mentions a type prefix (`Lcom/example/`) anywhere: its own type, super class,
 * interfaces, fields, method signatures, code, catch blocks and annotations. Rename package only
 * disassembles the classes that do, instead of every class of the DEX.
 */
internal object DexReferenceScan {

    fun references(cls: ClassDef, prefix: String): Boolean {
        fun t(type: CharSequence?): Boolean = type != null && type.toString().contains(prefix)

        if (t(cls.type) || t(cls.superclass) || cls.interfaces.any { t(it) }) return true
        if (annotations(cls.annotations, prefix)) return true
        for (field in cls.fields) {
            if (t(field.type) || annotations(field.annotations, prefix)) return true
            if (field.initialValue?.let { value(it, prefix) } == true) return true
        }
        for (method in cls.methods) {
            if (t(method.returnType) || method.parameterTypes.any { t(it) }) return true
            if (annotations(method.annotations, prefix)) return true
            if (method.parameters.any { annotations(it.annotations, prefix) }) return true
            val impl = method.implementation ?: continue
            for (block in impl.tryBlocks) {
                if (block.exceptionHandlers.any { t(it.exceptionType) }) return true
            }
            for (insn in impl.instructions) {
                val ref = (insn as? ReferenceInstruction)?.reference ?: continue
                if (reference(ref, prefix)) return true
            }
        }
        return false
    }

    private fun reference(ref: Reference, prefix: String): Boolean = when (ref) {
        is TypeReference -> ref.type.contains(prefix)
        is MethodReference -> ref.definingClass.contains(prefix) || ref.returnType.contains(prefix) ||
            ref.parameterTypes.any { it.toString().contains(prefix) }
        is FieldReference -> ref.definingClass.contains(prefix) || ref.type.contains(prefix)
        is StringReference -> ref.string.contains(prefix)
        // Call sites, method handles and protos: their text names every type they use.
        else -> ref.toString().contains(prefix)
    }

    private fun annotations(set: Set<Annotation>, prefix: String): Boolean =
        set.any { a -> a.type.contains(prefix) || a.elements.any { value(it.value, prefix) } }

    private fun value(v: EncodedValue, prefix: String): Boolean = when (v) {
        is TypeEncodedValue -> v.value.contains(prefix)
        is StringEncodedValue -> v.value.contains(prefix)
        is ArrayEncodedValue -> v.value.any { value(it, prefix) }
        is AnnotationEncodedValue -> v.type.contains(prefix) || v.elements.any { value(it.value, prefix) }
        is MethodEncodedValue -> reference(v.value, prefix)
        is FieldEncodedValue -> reference(v.value, prefix)
        else -> v.toString().contains(prefix)
    }
}
