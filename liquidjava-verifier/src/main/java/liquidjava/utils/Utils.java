package liquidjava.utils;

import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Scanner;
import java.util.Set;
import java.util.stream.Stream;

import liquidjava.rj_language.ast.formatter.FieldDisplayNames;
import liquidjava.utils.constants.Types;
import spoon.reflect.code.CtAssignment;
import spoon.reflect.code.CtBlock;
import spoon.reflect.code.CtExpression;
import spoon.reflect.code.CtFieldAccess;
import spoon.reflect.code.CtFieldWrite;
import spoon.reflect.code.CtFor;
import spoon.reflect.code.CtForEach;
import spoon.reflect.code.CtIf;
import spoon.reflect.code.CtSuperAccess;
import spoon.reflect.code.CtThisAccess;
import spoon.reflect.code.CtTry;
import spoon.reflect.code.CtUnaryOperator;
import spoon.reflect.code.CtVariableRead;
import spoon.reflect.code.CtWhile;
import spoon.reflect.cu.SourcePosition;
import spoon.reflect.declaration.CtAnnotation;
import spoon.reflect.declaration.CtConstructor;
import spoon.reflect.declaration.CtElement;
import spoon.reflect.declaration.CtMethod;
import spoon.reflect.factory.Factory;
import spoon.reflect.reference.CtFieldReference;
import spoon.reflect.reference.CtTypeReference;
import spoon.support.reflect.cu.position.SourcePositionImpl;

public class Utils {

    private static final Set<String> DEFAULT_NAMES = Set.of("old", "length", "addToIndex", "getFromIndex");
    private static final List<String> REFINEMENT_KEYS = List.of("value", "to", "from");

    /** Whether {@code name} is a function the refinement language provides, such as {@code length} */
    public static boolean isBuiltin(String name) {
        return DEFAULT_NAMES.contains(name);
    }

    public static CtTypeReference<?> getType(String type, Factory factory) {
        // TODO: complete with other types
        return switch (type) {
        case Types.INT -> factory.Type().INTEGER_PRIMITIVE;
        case Types.DOUBLE -> factory.Type().DOUBLE_PRIMITIVE;
        case Types.BOOLEAN -> factory.Type().BOOLEAN_PRIMITIVE;
        case Types.INT_LIST -> factory.createArrayReference(getType("int", factory));
        case Types.STRING -> factory.Type().STRING;
        case Types.LIST -> factory.Type().LIST;
        default -> factory.createReference(type);
        };
    }

    public static String getSimpleName(String name) {
        int lastDot = name.lastIndexOf('.');
        int lastDollar = name.lastIndexOf('$');
        int separator = Math.max(lastDot, lastDollar);
        return separator >= 0 ? name.substring(separator + 1) : name;
    }

    public static String qualifyName(String prefix, String name) {
        if (DEFAULT_NAMES.contains(name) || prefix.isEmpty())
            return name; // dont qualify
        return String.format("%s.%s", prefix, name);
    }

    /**
     * The context variable name of a field, {@code this#<declaring type>.<field>}; also records a static field for
     * display, since every field name of a verification is built here
     */
    public static String qualifyFieldName(CtFieldReference<?> field) {
        if (field.getDeclaringType() == null) // declaring class not resolved: matches no known field
            return "this#" + field.getSimpleName();
        String name = "this#" + field.getDeclaringType().getQualifiedName() + "." + field.getSimpleName();
        if (field.isStatic())
            FieldDisplayNames.recordStaticField(name);
        return name;
    }

    /**
     * The object through which a write updates a field of another object ({@code other} in {@code other.f = v} or
     * {@code other.f++}), used only to display that write; empty when the write is to a tracked field (see
     * {@link #accessesTrackedField}) or not a field write, and an empty string when the object is not in a variable
     */
    public static Optional<String> untrackedWriteReceiver(CtElement usage) {
        CtExpression<?> written = usage instanceof CtAssignment<?, ?> assignment ? assignment.getAssigned()
                : usage instanceof CtUnaryOperator<?> unary ? unary.getOperand() : null;
        if (!(written instanceof CtFieldWrite<?> write) || accessesTrackedField(write))
            return Optional.empty();
        return Optional
                .of(write.getTarget()instanceof CtVariableRead<?> read ? read.getVariable().getSimpleName() : "");
    }

    public static String getFile(CtElement element) {
        SourcePosition pos = element.getPosition();
        if (pos == null || pos.getFile() == null)
            return null;

        return pos.getFile().getAbsolutePath();
    }

    public static SourcePosition getRefinementPosition(CtElement element) {
        return getLiquidJavaAnnotations(element)
                .filter(annotation -> annotation.getAnnotationType().getQualifiedName()
                        .equals("liquidjava.specification.Refinement"))
                .map(annotation -> getAnnotationValuePosition(annotation.getValue("value"))).filter(Objects::nonNull)
                .findFirst().orElse(null);
    }

    // Get the position of the annotation with the given value
    public static SourcePosition getLJAnnotationPosition(CtElement element, String value) {
        String quotedValue = "\"" + value + "\"";
        return getLiquidJavaAnnotations(element).flatMap(annotation -> getLJAnnotationValues(annotation)
                .filter(expr -> quotedValue.equals(expr.toString())).map(expr -> {
                    return getAnnotationValuePosition(expr);
                })).findFirst().orElse(element.getPosition());
    }

    // Get the position of the first value of the first LJ annotation on the element
    public static SourcePosition getFirstLJAnnotationValuePosition(CtElement element) {
        return getLiquidJavaAnnotations(element)
                .map(annotation -> getLJAnnotationValues(annotation).map(Utils::getAnnotationValuePosition)
                        .filter(pos -> pos != null).findFirst()
                        .orElse(annotation.getPosition() != null ? annotation.getPosition() : element.getPosition()))
                .findFirst().orElse(element.getPosition());
    }

    public static SourcePosition getAnnotationValuePosition(CtElement value) {
        SourcePosition position = value.getPosition();
        if (position == null || !position.isValidPosition())
            return null;

        return (SourcePosition) new SourcePositionImpl(position.getCompilationUnit(), position.getSourceStart() + 1,
                position.getSourceEnd() - 1, position.getCompilationUnit().getLineSeparatorPositions());
    }

    private static Stream<CtAnnotation<?>> getLiquidJavaAnnotations(CtElement element) {
        return element.getAnnotations().stream().filter(Utils::isLiquidJavaAnnotation);
    }

    private static boolean isLiquidJavaAnnotation(CtAnnotation<?> annotation) {
        return annotation.getAnnotationType().getQualifiedName().startsWith("liquidjava.specification");
    }

    private static Stream<CtElement> getLJAnnotationValues(CtAnnotation<?> annotation) {
        Map<String, ?> values = annotation.getAllValues();
        return REFINEMENT_KEYS.stream().map(values::get).filter(CtElement.class::isInstance).map(CtElement.class::cast);
    }

    public static SourcePosition getRealPosition(CtElement element) {
        if (element instanceof CtBlock<?> block) {
            CtElement parent = block.getParent();
            if (parent instanceof CtIf ctIf) {
                if (ctIf.getThenStatement() == element) {
                    return ctIf.getPosition();
                }
            } else if (parent instanceof CtFor || parent instanceof CtForEach || parent instanceof CtWhile
                    || parent instanceof CtTry || parent instanceof CtMethod<?> || parent instanceof CtConstructor<?>) {
                return parent.getPosition();
            }
        }
        return element.getPosition();
    }

    public static String getExpressionFromPosition(SourcePosition position) {
        if (position == null || position.getFile() == null)
            return null;
        try (Scanner scanner = new Scanner(position.getFile())) {
            int currentLine = 1;
            while (scanner.hasNextLine()) {
                String line = scanner.nextLine();
                if (currentLine == position.getLine()) {
                    return line.substring(position.getColumn() - 2).trim();
                }
                currentLine++;
            }
        } catch (Exception e) {
            // ignore
        }
        return null;
    }

    /**
     * Whether the context variable {@link #qualifyFieldName} names the field accessed here: a static field, or a field
     * of the current object ({@code f}, {@code this.f}, {@code super.f}, {@code Outer.this.f}). A field of another
     * object ({@code other.f}) has its own value, which is not tracked in the context.
     */
    public static boolean accessesTrackedField(CtFieldAccess<?> access) {
        return access.getVariable().isStatic() || access.getTarget() == null
                || access.getTarget() instanceof CtThisAccess<?> || access.getTarget() instanceof CtSuperAccess<?>;
    }
}
