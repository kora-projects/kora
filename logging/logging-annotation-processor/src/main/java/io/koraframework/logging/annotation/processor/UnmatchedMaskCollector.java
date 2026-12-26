package io.koraframework.logging.annotation.processor;

import com.palantir.javapoet.ClassName;
import io.koraframework.annotation.processor.common.AnnotationUtils;
import io.koraframework.annotation.processor.common.CommonUtils;
import io.koraframework.logging.annotation.processor.MaskingRulesProcessor.MaskingRuleMeta;
import io.koraframework.logging.annotation.processor.MaskingRulesProcessor.VisitedType;
import io.koraframework.logging.annotation.processor.aop.LogAspectClassNames;

import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.AnnotationMirror;
import javax.lang.model.element.Element;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.element.VariableElement;
import javax.lang.model.type.ArrayType;
import javax.lang.model.type.DeclaredType;
import javax.lang.model.type.TypeKind;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.type.WildcardType;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Collects rules for the {@code @Mask} fields that the rules of {@link MaskingRulesProcessor} do not match, because the
 * field is behind a sealed type, a type argument, a wrapper or a recursive type, takes {@code @Mask} from an accessor of
 * a parent type, or is written under another name.
 * <p>
 * A field gets a rule for its path. A field of a type that repeats at any depth or is wrapped into a type with a custom
 * writer gets a rule for its name, and so does every field once the rules have grown to {@value MAX_SIZE}.
 */
final class UnmatchedMaskCollector {

    /** Rules and names in their paths, keeps the generated method below the 64 KB that the JVM allows. */
    private static final int MAX_SIZE = 3000;

    private final Elements elements;
    private final Types types;
    private final TypeElement root;
    private final Set<VisitedType> matchedTypes;
    private final Set<List<String>> matchedPaths = new HashSet<>();

    private final Map<TypeElement, WrittenType> writtenTypes = new LinkedHashMap<>();
    private final Set<TypeElement> maskedTypes = new HashSet<>();
    private final Map<TypeElement, Boolean> recursiveTypes = new HashMap<>();
    private final Set<TypeElement> typesByName = new HashSet<>();
    private final Set<VisitedType> visited = new HashSet<>();
    private final Set<UnmatchedField> unmatched = new LinkedHashSet<>();
    private int size;

    /**
     * @param matchedTypes types that {@code matchedRules} are collected from, with their paths
     */
    UnmatchedMaskCollector(ProcessingEnvironment env, TypeElement root, Set<VisitedType> matchedTypes, List<MaskingRuleMeta> matchedRules) {
        this.elements = env.getElementUtils();
        this.types = env.getTypeUtils();
        this.root = root;
        this.matchedTypes = matchedTypes;
        this.size = matchedRules.size();
        for (var rule : matchedRules) {
            this.matchedPaths.add(List.of(String.join(".", rule.path()).split("\\.")));
        }
    }

    List<MaskingRuleMeta> collect() {
        this.findWrittenTypes();
        this.findMaskedTypes();
        this.visit(this.root.asType(), List.of());
        return this.unmatched.stream()
            .map(field -> new MaskingRuleMeta(field.path(), field.strategy().asType(), true))
            .toList();
    }

    private void findWrittenTypes() {
        var queue = new ArrayDeque<>(List.of(this.root));
        while (!queue.isEmpty()) {
            var type = queue.remove();
            if (!this.writtenTypes.containsKey(type)) {
                var writtenType = this.parse(type);
                this.writtenTypes.put(type, writtenType);
                queue.addAll(writtenType.references());
            }
        }
    }

    private void findMaskedTypes() {
        var types = new ArrayList<>(this.writtenTypes.entrySet()).reversed();
        var size = -1;
        while (size != this.maskedTypes.size()) {
            size = this.maskedTypes.size();
            for (var type : types) {
                if (!type.getValue().masks().isEmpty() || type.getValue().references().stream().anyMatch(this.maskedTypes::contains)) {
                    this.maskedTypes.add(type.getKey());
                }
            }
        }
    }

    private void visit(TypeMirror type, List<String> path) {
        if (type instanceof ArrayType arrayType) {
            this.visit(arrayType.getComponentType(), path);
            return;
        }
        if (type instanceof WildcardType wildcardType && wildcardType.getExtendsBound() != null) {
            this.visit(wildcardType.getExtendsBound(), path);
            return;
        }
        if (!(type instanceof DeclaredType declaredType) || this.classesOf(type).stream().noneMatch(this.maskedTypes::contains)) {
            return;
        }
        var arguments = declaredType.getTypeArguments();
        if (CommonUtils.isMap(type)) {
            if (arguments.size() == 2) {
                this.visit(arguments.get(1), append(path, "*"));
            }
            return;
        }
        if (CommonUtils.isCollection(type) || isElementWrapper(declaredType)) {
            if (!arguments.isEmpty()) {
                this.visit(arguments.getFirst(), path);
            }
            return;
        }
        this.visitFields(declaredType, path);
    }

    private void visitFields(DeclaredType type, List<String> path) {
        if (!this.visited.add(new VisitedType(type.toString(), path))) {
            return;
        }
        var element = (TypeElement) type.asElement();
        if (!this.matchedTypes.contains(new VisitedType(element.getQualifiedName().toString(), path))) {
            this.size += path.size();
            if (this.size > MAX_SIZE || this.isRecursive(element)) {
                this.visitByName(type);
                return;
            }
        }

        var writtenType = this.writtenTypes.get(element);
        for (var mask : writtenType.masks()) {
            this.addUnmatched(append(path, mask.name()), mask.strategy());
        }
        for (var field : writtenType.fields()) {
            var fieldType = type.getTypeArguments().isEmpty() ? field.element().asType() : this.types.asMemberOf(type, field.element());
            this.visit(fieldType, append(path, field.name()));
        }
        for (var subtype : writtenType.subtypes()) {
            this.visitFields(this.withTypeArgumentsOf(type, subtype), path);
        }
        if (!writtenType.isTraversed()) {
            type.getTypeArguments().forEach(this::visitByName);
        }
    }

    private void visitByName(TypeMirror type) {
        var queue = new ArrayDeque<>(this.classesOf(type));
        while (!queue.isEmpty()) {
            var element = queue.remove();
            if (this.maskedTypes.contains(element) && this.typesByName.add(element)) {
                var writtenType = this.writtenTypes.get(element);
                writtenType.masks().forEach(mask -> this.addUnmatched(List.of(mask.name()), mask.strategy()));
                queue.addAll(writtenType.references());
            }
        }
    }

    private void addUnmatched(List<String> path, TypeElement strategy) {
        if (!this.matchedPaths.contains(path) && !this.matchedPaths.contains(List.of(path.getLast()))) {
            this.size += path.size();
            this.unmatched.add(new UnmatchedField(path, strategy));
        }
    }

    private boolean isRecursive(TypeElement type) {
        return this.recursiveTypes.computeIfAbsent(type, t -> {
            var reached = new HashSet<TypeElement>();
            var queue = new ArrayDeque<>(this.writtenTypes.get(t).references());
            while (!queue.isEmpty()) {
                var element = queue.remove();
                if (reached.add(element)) {
                    queue.addAll(this.writtenTypes.get(element).references());
                }
            }
            return reached.contains(t);
        });
    }

    private DeclaredType withTypeArgumentsOf(DeclaredType sealedType, TypeElement subtype) {
        var sealedArguments = sealedType.getTypeArguments();
        var arguments = new ArrayList<TypeMirror>(((DeclaredType) subtype.asType()).getTypeArguments());
        for (var supertype : this.types.directSupertypes(subtype.asType())) {
            if (supertype instanceof DeclaredType declaredType && declaredType.asElement().equals(sealedType.asElement())) {
                var parameters = declaredType.getTypeArguments();
                for (int i = 0; i < Math.min(parameters.size(), sealedArguments.size()); i++) {
                    var parameter = parameters.get(i);
                    var argument = sealedArguments.get(i);
                    arguments.replaceAll(a -> this.types.isSameType(a, parameter) ? argument : a);
                }
            }
        }
        if (arguments.stream().anyMatch(argument -> argument.getKind() == TypeKind.TYPEVAR)) {
            sealedArguments.forEach(this::visitByName);
        }
        return this.types.getDeclaredType(subtype, arguments.toArray(TypeMirror[]::new));
    }

    private WrittenType parse(TypeElement type) {
        if (type.getQualifiedName().toString().startsWith("java.")) {
            return new WrittenType(false, List.of(), List.of(), List.of(), Set.of());
        }
        var isSealed = type.getModifiers().contains(Modifier.SEALED);
        var isTraversed = isSealed || MaskingRulesProcessor.isJsonOrMasked(type);
        var typeMask = MaskingRulesProcessor.findMask(type);
        var accessorMasks = this.accessorMasks(type, isTraversed);
        var nameConverter = CommonUtils.getNameConverter(type);
        var masks = new ArrayList<MaskedField>();
        var fields = new ArrayList<WrittenField>();
        var references = new LinkedHashSet<TypeElement>();
        for (var field : ElementFilter.fieldsIn(type.getEnclosedElements())) {
            if (field.getModifiers().contains(Modifier.STATIC) || AnnotationUtils.findAnnotation(field, LogAspectClassNames.jsonSkip) != null) {
                continue;
            }
            var name = writtenName(field, nameConverter);
            var fieldMask = MaskingRulesProcessor.findMask(field);
            var mask = fieldMask != null ? fieldMask : accessorMasks.get(field.getSimpleName().toString());
            if (mask != null) {
                masks.add(new MaskedField(name, this.strategy(mask, typeMask)));
            } else if (isTraversed) {
                fields.add(new WrittenField(name, field));
                references.addAll(this.classesOf(field.asType()));
            }
        }
        var subtypes = isSealed
            ? type.getPermittedSubclasses().stream().map(permitted -> (TypeElement) this.types.asElement(permitted)).toList()
            : List.<TypeElement>of();
        references.addAll(subtypes);
        return new WrittenType(isTraversed, masks, fields, subtypes, references);
    }

    private static String writtenName(VariableElement field, CommonUtils.NameConverter nameConverter) {
        var name = field.getSimpleName().toString();
        var jsonField = AnnotationUtils.findAnnotation(field, LogAspectClassNames.jsonField);
        if (jsonField != null) {
            var value = AnnotationUtils.<String>parseAnnotationValueWithoutDefault(jsonField, "value");
            return value == null || value.isBlank() ? name : value;
        }
        return nameConverter == null ? name : nameConverter.convert(name);
    }

    /**
     * @return {@code @Mask} of the accessors by field name, those of the type itself take precedence over inherited ones
     */
    private Map<String, AnnotationMirror> accessorMasks(TypeElement type, boolean withInherited) {
        var masks = new HashMap<String, AnnotationMirror>();
        var supertypes = new LinkedHashSet<>(List.of(type));
        var queue = new ArrayDeque<>(supertypes);
        while (!queue.isEmpty()) {
            var element = queue.remove();
            for (var method : ElementFilter.methodsIn(element.getEnclosedElements())) {
                var mask = method.getParameters().isEmpty() ? MaskingRulesProcessor.findMask(method) : null;
                if (mask != null) {
                    var name = method.getSimpleName().toString();
                    masks.putIfAbsent(name, mask);
                    if (name.startsWith("get") && name.length() > "get".length()) {
                        masks.putIfAbsent(CommonUtils.decapitalize(name.substring("get".length())), mask);
                    }
                }
            }
            for (var supertype : withInherited ? this.types.directSupertypes(element.asType()) : List.<TypeMirror>of()) {
                var superElement = (TypeElement) this.types.asElement(supertype);
                if (supertypes.add(superElement)) {
                    queue.add(superElement);
                }
            }
        }
        return masks;
    }

    private TypeElement strategy(AnnotationMirror mask, AnnotationMirror typeMask) {
        var strategy = (TypeElement) this.types.asElement(MaskingRulesProcessor.maskStrategy(this.elements, mask, typeMask));
        return this.isUsable(strategy) ? strategy : this.elements.getTypeElement(LogAspectClassNames.maskingFull.canonicalName());
    }

    /**
     * @return whether the generated module can take a strategy of this type as a parameter
     */
    private boolean isUsable(TypeElement strategy) {
        var isSamePackage = this.elements.getPackageOf(strategy).equals(this.elements.getPackageOf(this.root));
        for (Element element = strategy; element.getKind() != ElementKind.PACKAGE; element = element.getEnclosingElement()) {
            var modifiers = element.getModifiers();
            if (modifiers.contains(Modifier.PRIVATE) || !isSamePackage && !modifiers.contains(Modifier.PUBLIC)) {
                return false;
            }
        }
        return strategy.getTypeParameters().isEmpty();
    }

    private Set<TypeElement> classesOf(TypeMirror type) {
        var classes = new LinkedHashSet<TypeElement>();
        this.addClassesOf(type, classes);
        return classes;
    }

    private void addClassesOf(TypeMirror type, Collection<TypeElement> classes) {
        if (type instanceof ArrayType arrayType) {
            this.addClassesOf(arrayType.getComponentType(), classes);
        } else if (type instanceof WildcardType wildcardType && wildcardType.getExtendsBound() != null) {
            this.addClassesOf(wildcardType.getExtendsBound(), classes);
        } else if (type instanceof DeclaredType declaredType) {
            classes.add((TypeElement) declaredType.asElement());
            declaredType.getTypeArguments().forEach(argument -> this.addClassesOf(argument, classes));
        }
    }

    private static boolean isElementWrapper(DeclaredType type) {
        var name = ClassName.get((TypeElement) type.asElement());
        return name.equals(LogAspectClassNames.jsonNullable) || name.equals(ClassName.get(Iterable.class));
    }

    private static List<String> append(List<String> path, String name) {
        var result = new ArrayList<>(path);
        result.add(name);
        return result;
    }

    /**
     * @param isTraversed whether the fields without {@code @Mask} are followed
     * @param references  classes mentioned in the types of {@code fields}, and {@code subtypes}
     */
    private record WrittenType(boolean isTraversed, List<MaskedField> masks, List<WrittenField> fields, List<TypeElement> subtypes, Set<TypeElement> references) {}

    private record WrittenField(String name, VariableElement element) {}

    private record MaskedField(String name, TypeElement strategy) {}

    private record UnmatchedField(List<String> path, TypeElement strategy) {}
}
