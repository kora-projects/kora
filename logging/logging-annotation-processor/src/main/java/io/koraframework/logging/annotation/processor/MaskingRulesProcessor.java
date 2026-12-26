package io.koraframework.logging.annotation.processor;

import com.palantir.javapoet.*;
import io.koraframework.annotation.processor.common.*;
import io.koraframework.logging.annotation.processor.aop.LogAspectClassNames;

import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.*;
import javax.lang.model.type.*;
import javax.lang.model.util.ElementFilter;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import javax.tools.Diagnostic;
import java.util.*;

public final class MaskingRulesProcessor {

    private final ProcessingEnvironment env;
    private final Elements elements;
    private final Types types;

    public MaskingRulesProcessor(ProcessingEnvironment env) {
        this.env = env;
        this.elements = env.getElementUtils();
        this.types = env.getTypeUtils();
    }

    public void generate(TypeElement root) {
        var packageName = this.elements.getPackageOf(root).getQualifiedName().toString();
        var className = metadataName(root);
        if (this.elements.getTypeElement(packageName + "." + className) != null) {
            return;
        }

        var ruleSet = new MaskingRuleSet(this.maskingFull());
        this.visit((DeclaredType) root.asType(), List.of(), new HashSet<>(), false, ruleSet);
        var rules = ruleSet.rules();
        var strategies = this.strategies(rules);

        var rootType = TypeName.get(root.asType());
        var rulesType = ParameterizedTypeName.get(LogAspectClassNames.maskingRules, rootType);
        var typeBuilder = TypeSpec.interfaceBuilder(className)
            .addModifiers(Modifier.PUBLIC)
            .addAnnotation(CommonClassNames.module)
            .addAnnotation(AnnotationUtils.generated(MaskingRulesProcessor.class))
            .addOriginatingElement(root)
            .addMethod(this.factoryMethod(root, rulesType, rules, strategies));

        CommonUtils.safeWriteTo(this.env, JavaFile.builder(packageName, typeBuilder.build()).build());
    }

    private MethodSpec factoryMethod(TypeElement root, TypeName rulesType, List<MaskingRuleSet.Rule> rules, Map<String, StrategyMeta> strategies) {
        var method = MethodSpec.methodBuilder(CommonUtils.decapitalize(root.getSimpleName().toString()) + "MaskingRules")
            .addModifiers(Modifier.PUBLIC, Modifier.DEFAULT)
            .addAnnotation(CommonClassNames.defaultComponent)
            .returns(rulesType);
        for (var strategy : strategies.values()) {
            method.addParameter(TypeName.get(strategy.type()), strategy.fieldName());
        }
        method.addCode(this.rulesCode(root, rules, strategies));
        return method.build();
    }

    private CodeBlock rulesCode(TypeElement root, List<MaskingRuleSet.Rule> rules, Map<String, StrategyMeta> strategies) {
        var code = CodeBlock.builder()
            .addStatement("var rules = $T.builder($T.class)", LogAspectClassNames.maskingRules, TypeName.get(root.asType()));
        for (var rule : rules) {
            var strategy = strategies.get(rule.strategy().toString());
            code.addStatement("rules.mask($S, $N)", String.join(".", rule.path()), strategy.fieldName());
        }
        return code.addStatement("return rules.build()").build();
    }

    private Map<String, StrategyMeta> strategies(List<MaskingRuleSet.Rule> rules) {
        var strategies = new LinkedHashMap<String, StrategyMeta>();
        for (var rule : rules) {
            strategies.computeIfAbsent(rule.strategy().toString(), k -> new StrategyMeta(rule.strategy(), "strategy" + strategies.size()));
        }
        return strategies;
    }

    private void visit(DeclaredType type, List<String> path, Set<String> branch, boolean inferred, MaskingRuleSet rules) {
        var element = (TypeElement) type.asElement();
        var name = element.getQualifiedName().toString();
        if (!this.isTraversed(element) || branch.contains(name) || inferred && rules.isMatchedByName(name)) {
            this.visitByName(type, rules);
            return;
        }

        branch.add(name);
        var isInferred = inferred || !this.isJsonOrMasked(element);
        var typeMask = findMask(element);
        for (var field : this.parse(element)) {
            var fieldPath = new ArrayList<>(path);
            fieldPath.add(field.jsonName());
            if (field.mask() != null) {
                rules.addPath(fieldPath, this.maskStrategy(field.mask(), typeMask), isInferred);
                continue;
            }
            var declaredType = field.element().asType();
            var fieldType = type.getTypeArguments().isEmpty() ? declaredType : this.types.asMemberOf(type, field.element());
            this.visitFieldType(fieldType, fieldPath, branch, isInferred || !this.types.isSameType(fieldType, declaredType), rules);
        }
        if (isSealed(element)) {
            for (var permitted : element.getPermittedSubclasses()) {
                var subtype = this.withTypeArgumentsOf(type, (TypeElement) this.types.asElement(permitted), rules);
                this.visit(subtype, path, branch, true, rules);
            }
        }
        branch.remove(name);
    }

    private void visitFieldType(TypeMirror type, List<String> path, Set<String> branch, boolean inferred, MaskingRuleSet rules) {
        if (type.getKind() == TypeKind.ARRAY && type instanceof ArrayType arrayType) {
            this.visitFieldType(arrayType.getComponentType(), path, branch, inferred, rules);
            return;
        }
        if (type instanceof WildcardType wildcardType && wildcardType.getExtendsBound() != null) {
            this.visitFieldType(wildcardType.getExtendsBound(), path, branch, true, rules);
            return;
        }
        if (type.getKind() != TypeKind.DECLARED || !(type instanceof DeclaredType declaredType)) {
            return;
        }
        var isJsonNullable = isJsonNullable(declaredType);
        if (CommonUtils.isCollection(type) || isJsonNullable) {
            if (!declaredType.getTypeArguments().isEmpty()) {
                this.visitFieldType(declaredType.getTypeArguments().get(0), path, branch, inferred || isJsonNullable, rules);
            }
            return;
        }
        if (CommonUtils.isMap(type)) {
            if (declaredType.getTypeArguments().size() >= 2) {
                var valuePath = new ArrayList<>(path);
                valuePath.add("*");
                this.visitFieldType(declaredType.getTypeArguments().get(1), valuePath, branch, inferred, rules);
            }
            return;
        }

        this.visit(declaredType, path, branch, inferred, rules);
    }

    /**
     * Masks by name the fields of a type whose path is not known: it repeats at any depth or is wrapped into a type
     * with a custom writer. Every class is visited once, its type arguments are visited where they are written.
     */
    private void visitByName(TypeMirror type, MaskingRuleSet rules) {
        if (type instanceof ArrayType arrayType) {
            this.visitByName(arrayType.getComponentType(), rules);
            return;
        }
        if (type instanceof WildcardType wildcardType && wildcardType.getExtendsBound() != null) {
            this.visitByName(wildcardType.getExtendsBound(), rules);
            return;
        }
        if (type.getKind() != TypeKind.DECLARED || !(type instanceof DeclaredType declaredType)) {
            return;
        }
        for (var argument : declaredType.getTypeArguments()) {
            this.visitByName(argument, rules);
        }
        var element = (TypeElement) declaredType.asElement();
        if (!rules.addTypeByName(element.getQualifiedName().toString())) {
            return;
        }
        if (!this.isTraversed(element)) {
            this.warnIfMasked(element);
            return;
        }
        var typeMask = findMask(element);
        for (var field : this.parse(element)) {
            if (field.mask() != null) {
                rules.addName(field.jsonName(), this.maskStrategy(field.mask(), typeMask));
            } else {
                this.visitByName(field.element().asType(), rules);
            }
        }
        for (var permitted : element.getPermittedSubclasses()) {
            this.visitByName(permitted, rules);
        }
    }

    private void warnIfMasked(TypeElement type) {
        if (type.getEnclosedElements().stream().anyMatch(e -> findMask(e) != null)) {
            this.env.getMessager().printMessage(Diagnostic.Kind.WARNING, "@Mask on fields of %s is ignored: masking rules are generated only for types annotated with @Json or @Mask".formatted(type), type);
        }
    }

    private DeclaredType withTypeArgumentsOf(DeclaredType sealedType, TypeElement permitted, MaskingRuleSet rules) {
        var sealedArguments = sealedType.getTypeArguments();
        var arguments = new ArrayList<TypeMirror>(((DeclaredType) permitted.asType()).getTypeArguments());
        for (var supertype : this.types.directSupertypes(permitted.asType())) {
            if (supertype instanceof DeclaredType declaredType && declaredType.asElement().equals(sealedType.asElement())) {
                for (int i = 0; i < sealedArguments.size(); i++) {
                    var parameter = declaredType.getTypeArguments().get(i);
                    var argument = sealedArguments.get(i);
                    arguments.replaceAll(a -> this.types.isSameType(a, parameter) ? argument : a);
                }
            }
        }
        if (arguments.stream().anyMatch(a -> a.getKind() == TypeKind.TYPEVAR)) {
            sealedArguments.forEach(argument -> this.visitByName(argument, rules));
        }
        return this.types.getDeclaredType(permitted, arguments.toArray(TypeMirror[]::new));
    }

    private static boolean isJsonNullable(DeclaredType type) {
        return ((TypeElement) type.asElement()).getQualifiedName().contentEquals(LogAspectClassNames.jsonNullable.canonicalName());
    }

    private static boolean isSealed(TypeElement type) {
        return type.getModifiers().contains(Modifier.SEALED);
    }

    private boolean isTraversed(TypeElement type) {
        return isSealed(type) || this.isJsonOrMasked(type);
    }

    private TypeMirror maskStrategy(AnnotationMirror mask, AnnotationMirror typeMask) {
        var strategyType = AnnotationUtils.<TypeMirror>parseAnnotationValueWithoutDefault(mask, "value");
        if (strategyType != null) {
            return strategyType;
        }
        if (typeMask != null) {
            return AnnotationUtils.parseAnnotationValue(this.elements, typeMask, "value");
        }
        return this.maskingFull();
    }

    private TypeMirror maskingFull() {
        return this.elements.getTypeElement(LogAspectClassNames.maskingFull.canonicalName()).asType();
    }

    private List<MaskingField> parse(TypeElement type) {
        var fields = new ArrayList<MaskingField>();
        var nameConverter = CommonUtils.getNameConverter(type);
        if (type.getKind() == ElementKind.RECORD) {
            for (var enclosed : type.getEnclosedElements()) {
                if (!(enclosed instanceof RecordComponentElement component)) {
                    continue;
                }
                if (AnnotationUtils.findAnnotation(component, LogAspectClassNames.jsonSkip) != null) {
                    continue;
                }
                var accessor = this.findRecordAccessor(type, component);
                var jsonName = this.jsonName(component, nameConverter);
                var mask = findMask(component, accessor);
                fields.add(new MaskingField(jsonName, component, mask != null ? mask : this.findInheritedMask(type.asType(), component.getSimpleName())));
            }
        } else {
            for (var enclosed : type.getEnclosedElements()) {
                if (enclosed.getKind() != ElementKind.FIELD || !(enclosed instanceof VariableElement field)) {
                    continue;
                }
                if (field.getModifiers().contains(Modifier.STATIC)) {
                    continue;
                }
                if (AnnotationUtils.findAnnotation(field, LogAspectClassNames.jsonSkip) != null) {
                    continue;
                }
                var jsonName = this.jsonName(field, nameConverter);
                var accessor = this.findAccessor(type, field);
                var mask = accessor == null ? findMask(field) : findMask(field, accessor);
                if (mask == null && accessor != null) {
                    mask = this.findInheritedMask(type.asType(), accessor.getSimpleName());
                }
                fields.add(new MaskingField(jsonName, field, mask));
            }
        }
        return fields;
    }

    private String jsonName(Element field, CommonUtils.NameConverter nameConverter) {
        var jsonField = AnnotationUtils.findAnnotation(field, LogAspectClassNames.jsonField);
        if (jsonField != null) {
            var value = AnnotationUtils.<String>parseAnnotationValueWithoutDefault(jsonField, "value");
            return value != null && !value.isBlank() ? value : field.getSimpleName().toString();
        }
        var name = field.getSimpleName().toString();
        return nameConverter == null ? name : nameConverter.convert(name);
    }

    private ExecutableElement findRecordAccessor(TypeElement type, RecordComponentElement component) {
        return CommonUtils.findMethods(type, m -> m.contains(Modifier.PUBLIC))
            .stream()
            .filter(m -> m.getParameters().isEmpty())
            .filter(m -> m.getSimpleName().contentEquals(component.getSimpleName()))
            .findFirst()
            .orElse(null);
    }

    private ExecutableElement findAccessor(TypeElement type, VariableElement field) {
        var name = field.getSimpleName().toString();
        var capitalized = CommonUtils.capitalize(name);
        return CommonUtils.findMethods(type, m -> m.contains(Modifier.PUBLIC))
            .stream()
            .filter(m -> m.getParameters().isEmpty())
            .filter(m -> m.getSimpleName().contentEquals(name) || m.getSimpleName().contentEquals("get" + capitalized))
            .findFirst()
            .orElse(null);
    }

    private AnnotationMirror findInheritedMask(TypeMirror type, Name accessorName) {
        for (var supertype : this.types.directSupertypes(type)) {
            for (var method : ElementFilter.methodsIn(this.types.asElement(supertype).getEnclosedElements())) {
                var mask = findMask(method);
                if (mask != null && method.getParameters().isEmpty() && method.getSimpleName().equals(accessorName)) {
                    return mask;
                }
            }
            var mask = this.findInheritedMask(supertype, accessorName);
            if (mask != null) {
                return mask;
            }
        }
        return null;
    }

    private boolean isJsonOrMasked(TypeElement typeElement) {
        return AnnotationUtils.findAnnotation(typeElement, LogAspectClassNames.json) != null
            || AnnotationUtils.findAnnotation(typeElement, LogAspectClassNames.jsonWriter) != null
            || AnnotationUtils.findAnnotation(typeElement, LogAspectClassNames.mask) != null;
    }

    private static AnnotationMirror findMask(Element... elements) {
        for (var element : elements) {
            var mask = AnnotationUtils.findAnnotation(element, LogAspectClassNames.mask);
            if (mask != null) {
                return mask;
            }
        }
        return null;
    }

    public static String metadataName(TypeElement type) {
        return NameUtils.generatedType(type, "MaskingRulesModule");
    }

    private record MaskingField(String jsonName, Element element, AnnotationMirror mask) {}

    private record StrategyMeta(TypeMirror type, String fieldName) {}
}
