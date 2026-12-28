package liquidjava.utils;

import java.util.Arrays;
import java.util.List;

import liquidjava.utils.constants.Formats;
import spoon.reflect.declaration.CtEnum;
import spoon.reflect.reference.CtTypeReference;

/** Names of the constants of enum types, declared in the analyzed sources or outside them. */
public final class EnumConstants {

    private EnumConstants() {
    }

    /**
     * The names of the constants of an enum type, in declaration order. For an enum declared in the analyzed sources
     * these come from its declaration; for an enum outside them (a JDK or library enum) they are read from the class by
     * reflection. Empty when the type is not an enum or its constants cannot be read.
     */
    public static List<String> names(CtTypeReference<?> type) {
        if (type == null || !type.isEnum())
            return List.of();
        if (type.getDeclaration()instanceof CtEnum<?> enumDecl)
            return enumDecl.getEnumValues().stream().map(ev -> ev.getSimpleName()).toList();
        try {
            Class<?> cls = type.getActualClass();
            if (!cls.isEnum())
                return List.of();
            Object[] constants = cls.getEnumConstants();
            return constants == null ? List.of()
                    : Arrays.stream(constants).map(c -> ((java.lang.Enum<?>) c).name()).toList();
        } catch (RuntimeException | LinkageError ignored) {
            return List.of();
        }
    }

    /** The name the constant {@code value} of an enum type is translated from, which denotes that constant */
    public static String translatedName(CtTypeReference<?> type, String value) {
        return String.format(Formats.ENUM, type.getSimpleName(), value);
    }

    /** Whether {@code value} is a constant of the enum type */
    public static boolean hasConstant(CtTypeReference<?> type, String value) {
        return names(type).contains(value);
    }
}
