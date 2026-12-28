package io.koraframework.aop.annotation.processor;

import com.palantir.javapoet.*;
import io.koraframework.annotation.processor.common.*;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeKind;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import java.util.*;

public class AopProcessor {
    private static final Logger log = LoggerFactory.getLogger(AopProcessor.class);

    private final List<KoraAspect> aspects;
    private final Types types;
    private final Elements elements;

    public AopProcessor(Types types, Elements elements, List<KoraAspect> aspects) {
        this.aspects = aspects;
        this.types = types;
        this.elements = elements;
    }

    private static class TypeFieldFactory implements KoraAspect.FieldFactory {
        private final Types types;
        private final Set<String> fieldNames = new HashSet<>();
        private final Map<ConstructorParamKey, String> constructorParams = new LinkedHashMap<>();
        private final Map<ConstructorInitializedParamKey, String> constructorInitializedParams = new LinkedHashMap<>();

        private record ConstructorParamKey(TypeName type, List<AnnotationSpec> annotations, Types types) {}

        private record ConstructorInitializedParamKey(TypeName type, CodeBlock initializer, Types types) {}

        private TypeFieldFactory(Types types, Collection<String> reservedNames) {
            this.types = types;
            this.fieldNames.addAll(reservedNames);
        }

        public void addFields(TypeSpec.Builder typeBuilder) {
            for (var entry : this.constructorParams.entrySet()) {
                var name = entry.getValue();
                var fd = entry.getKey();
                typeBuilder.addField(FieldSpec.builder(fd.type(), name, Modifier.PRIVATE, Modifier.FINAL)
                    .build());
            }
            for (var entry : this.constructorInitializedParams.entrySet()) {
                var name = entry.getValue();
                var fd = entry.getKey();
                typeBuilder.addField(FieldSpec.builder(fd.type(), name, Modifier.PRIVATE, Modifier.FINAL)
                    .build());
            }
        }

        @Override
        public String constructorParam(TypeName type, List<AnnotationSpec> annotations) {
            return this.constructorParams.computeIfAbsent(new ConstructorParamKey(type, annotations, this.types), this::computeFieldName);
        }

        @Override
        public String constructorInitialized(TypeName type, CodeBlock initializer) {
            return this.constructorInitializedParams.computeIfAbsent(new ConstructorInitializedParamKey(type, initializer, this.types), this::computeFieldName);
        }

        public void enrichConstructor(MethodSpec.Builder constructorBuilder) {
            for (var entry : this.constructorParams.entrySet()) {
                var name = entry.getValue();
                var fd = entry.getKey();
                constructorBuilder.addParameter(ParameterSpec.builder(fd.type(), name)
                    .addAnnotations(fd.annotations())
                    .build());
                constructorBuilder.addCode("this.$L = $L;\n", name, name);
            }
            for (var entry : this.constructorInitializedParams.entrySet()) {
                var name = entry.getValue();
                var fd = entry.getKey();
                constructorBuilder.addCode("this.$L = $L;\n", name, fd.initializer);
            }
        }

        private String computeFieldName(ConstructorParamKey key) {
            var qualifiedType = key.type().withoutAnnotations().toString();
            if (qualifiedType.indexOf('<') > 0) {
                qualifiedType = qualifiedType.substring(0, qualifiedType.indexOf('<'));
            }

            var dotIndex = qualifiedType.lastIndexOf('.');
            var shortName = dotIndex < 0
                ? CommonUtils.decapitalize(qualifiedType)
                : CommonUtils.decapitalize(qualifiedType.substring(dotIndex + 1));
            for (int i = 1; i < Integer.MAX_VALUE; i++) {
                var name = shortName + i;
                if (this.fieldNames.add(name)) {
                    return name;
                }
            }
            // never gonna happen

            throw new IllegalStateException("""
                Kora internal error: failed to allocate a unique AOP proxy field name for type '%s'.

                This should be unreachable because field names are generated with an increasing numeric suffix.
                """.formatted(key.type()).trim());
        }

        private String computeFieldName(ConstructorInitializedParamKey key) {
            var qualifiedType = key.type().toString();
            if (qualifiedType.indexOf('<') > 0) {
                qualifiedType = qualifiedType.substring(0, qualifiedType.indexOf('<'));
            }

            var dotIndex = qualifiedType.lastIndexOf('.');
            var shortName = dotIndex < 0
                ? CommonUtils.decapitalize(qualifiedType)
                : CommonUtils.decapitalize(qualifiedType.substring(dotIndex + 1));
            for (int i = 1; i < Integer.MAX_VALUE; i++) {
                var name = shortName + i;
                if (this.fieldNames.add(name)) {
                    return name;
                }
            }
            // never gonna happen
            throw new IllegalStateException("""
                Kora internal error: failed to allocate a unique AOP proxy field name for initialized type '%s'.

                This should be unreachable because field names are generated with an increasing numeric suffix.
                """.formatted(key.type()).trim());
        }
    }


    public TypeSpec applyAspects(TypeElement typeElement) {
        var constructor = AopUtils.findAopConstructor(typeElement);
        if (constructor == null) {
            throw new ProcessingErrorException(aopConstructorError(typeElement), typeElement);
        }
        var typeLevelAspects = new ArrayList<KoraAspect>();
        for (var am : typeElement.getAnnotationMirrors()) {
            for (var aspect : this.aspects) {
                if (aspect.getSupportedAnnotationTypes().contains(am.getAnnotationType().toString())) {
                    if (!typeLevelAspects.contains(aspect)) {
                        typeLevelAspects.add(aspect);
                    }
                }
            }
        }
        log.trace("Type level aspects for {}: {}", typeElement, typeLevelAspects);


        var typeBuilder = TypeSpec.classBuilder(AopUtils.aopProxyName(typeElement))
            .addOriginatingElement(typeElement)
            .superclass(typeElement.asType())
            .addModifiers(Modifier.PUBLIC, Modifier.FINAL)
            .addAnnotation(CommonClassNames.aopProxy);
        for (var typeParameter : typeElement.getTypeParameters()) {
            typeBuilder.addTypeVariable(TypeVariableName.get(typeParameter));
        }

        var constructorParameterNames = constructor.getParameters().stream().map(p -> p.getSimpleName().toString()).toList();
        var typeFieldFactory = new TypeFieldFactory(this.types, constructorParameterNames);
        var aopContext = new KoraAspect.AspectContext(typeBuilder, typeFieldFactory);

        var tag = TagUtils.parseTagValue(typeElement);
        if (tag != null && !tag.isEmpty()) {
            typeBuilder.addAnnotation(TagUtils.makeAnnotationSpec(tag));
        }
        if (AnnotationUtils.isAnnotationPresent(typeElement, CommonClassNames.root)) {
            typeBuilder.addAnnotation(CommonClassNames.root);
        }
        if (AnnotationUtils.isAnnotationPresent(typeElement, CommonClassNames.defaultComponent)) {
            typeBuilder.addAnnotation(CommonClassNames.defaultComponent);
        }
        var conditional = AnnotationUtils.findAnnotation(typeElement, CommonClassNames.conditional);
        if (conditional != null) {
            typeBuilder.addAnnotation(AnnotationSpec.get(conditional));
        }

        var appliedProcessors = new LinkedHashSet<String>();
        appliedProcessors.add(AopAnnotationProcessor.class.getCanonicalName());

        var typeMethods = CommonUtils.findMethods(typeElement, m -> !m.contains(Modifier.STATIC) && !m.contains(Modifier.PRIVATE) && !m.contains(Modifier.FINAL));
        for (var typeMethod : typeMethods) {
            var methodLevelTypeAspects = new ArrayList<>(typeLevelAspects);
            var methodLevelAspects = new ArrayList<KoraAspect>();
            var methodParameterLevelAspects = new ArrayList<KoraAspect>();
            for (var am : typeMethod.getAnnotationMirrors()) {
                for (var aspect : this.aspects) {
                    if (aspect.getSupportedAnnotationTypes().contains(am.getAnnotationType().toString())) {
                        if (!methodLevelAspects.contains(aspect)) {
                            methodLevelAspects.add(aspect);
                        }
                        methodLevelTypeAspects.remove(aspect);
                    }
                }
            }
            for (var parameter : typeMethod.getParameters()) {
                for (var am : parameter.getAnnotationMirrors()) {
                    for (var aspect : this.aspects) {
                        if (aspect.getSupportedAnnotationTypes().contains(am.getAnnotationType().toString())) {
                            if (!methodParameterLevelAspects.contains(aspect) && !methodLevelAspects.contains(aspect)) {
                                methodParameterLevelAspects.add(aspect);
                            }
                            methodLevelTypeAspects.remove(aspect);
                        }
                    }
                }
            }

            if (methodLevelTypeAspects.isEmpty() && methodLevelAspects.isEmpty() && methodParameterLevelAspects.isEmpty()) {
                continue;
            }
            log.trace("Method level aspects for {}#{}: {}", typeElement, typeMethod.getSimpleName(), methodLevelAspects);
            var aspectsToApply = new ArrayList<>(methodLevelTypeAspects);
            aspectsToApply.addAll(methodLevelAspects);
            aspectsToApply.addAll(methodParameterLevelAspects);
            var superCall = "super." + typeMethod.getSimpleName();
            var overridenMethod = MethodSpec.overriding(typeMethod);
            Collections.reverse(aspectsToApply);

            var names = new HashSet<String>();
            for (var aspect : aspectsToApply) {
                var result = aspect.apply(typeMethod, superCall, aopContext);
                if (result instanceof KoraAspect.ApplyResult.Noop) {
                    continue;
                }

                var methodBody = (KoraAspect.ApplyResult.MethodBody) result;
                var methodNameBase = "_" + typeMethod.getSimpleName() + "_AopProxy_" + aspect.getClass().getSimpleName();
                var methodName = "_" + typeMethod.getSimpleName() + "_AopProxy_" + aspect.getClass().getSimpleName();
                for (int i = 0; i < Integer.MAX_VALUE; i++) {
                    if (names.add(methodName)) {
                        break;
                    } else {
                        methodName = methodNameBase + i;
                    }
                }
                superCall = methodName;
                var m = MethodSpec.methodBuilder(methodName)
                    .addModifiers(Modifier.PRIVATE)
                    .addCode(methodBody.codeBlock());
                for (var parameter : typeMethod.getParameters()) {
                    m.addParameter(ParameterSpec.builder(TypeName.get(parameter.asType()), parameter.getSimpleName().toString()).build());
                }
                for (var typeParameter : typeMethod.getTypeParameters()) {
                    m.addTypeVariable(TypeVariableName.get(typeParameter));
                }
                for (var exception : typeMethod.getThrownTypes()) {
                    m.addException(TypeName.get(exception));
                }
                m.returns(TypeName.get(typeMethod.getReturnType()));
                typeBuilder.addMethod(m.build());

                appliedProcessors.add(aspect.getClass().getCanonicalName());
            }
            var b = CodeBlock.builder();
            if (typeMethod.getReturnType().getKind() != TypeKind.VOID) {
                b.add("return ");
            }
            if (superCall.startsWith("super.")) {
                b.add("$L(", superCall);
            } else {
                b.add("this.$L(", superCall);
            }
            for (int i = 0; i < typeMethod.getParameters().size(); i++) {
                if (i > 0) {
                    b.add(", ");
                }
                var parameter = typeMethod.getParameters().get(i);
                b.add("$L", parameter);
            }
            b.add(");\n");
            overridenMethod.addCode(b.build());
            typeBuilder.addMethod(overridenMethod.build());
        }

        var generated = appliedProcessors.stream()
            .map(a -> CodeBlock.of("$S", a))
            .collect(CodeBlock.joining(", ", "{", "}"));

        typeBuilder.addAnnotation(AnnotationUtils.generated(generated));


        if (AnnotationUtils.findAnnotation(typeElement, CommonClassNames.component) != null) {
            typeBuilder.addAnnotation(CommonClassNames.component);
        }

        var constructorBuilder = MethodSpec.constructorBuilder()
            .addModifiers(Modifier.PUBLIC);
        constructorBuilder.addCode("super(");
        for (int i = 0; i < constructor.getParameters().size(); i++) {
            if (i > 0) {
                constructorBuilder.addCode(", ");
            }
            var parameter = constructor.getParameters().get(i);
            constructorBuilder.addCode("$L", parameter);
            var parameterSpec = ParameterSpec.get(parameter);
            var tags = TagUtils.parseTagValue(parameter);

            if (tags != null) {
                parameterSpec = parameterSpec.toBuilder().addAnnotation(TagUtils.makeAnnotationSpec(tags)).build();
            }
            if (CommonUtils.isNullable(parameter)) {
                parameterSpec = ParameterSpec.builder(
                    parameterSpec.type().annotated(CommonClassNames.nullableAnnotation),
                    parameterSpec.name(),
                    parameterSpec.modifiers().toArray(new Modifier[0])
                ).build();
            }

            constructorBuilder.addParameter(parameterSpec);
        }
        constructorBuilder.addCode(");\n");
        for (var thrownType : constructor.getThrownTypes()) {
            constructorBuilder.addException(TypeName.get(thrownType));
        }
        typeFieldFactory.addFields(typeBuilder);
        typeFieldFactory.enrichConstructor(constructorBuilder);
        typeBuilder.addMethod(constructorBuilder.build());

        return typeBuilder.build();
    }

    private static String aopConstructorError(TypeElement typeElement) {
        return """
            AOP proxy cannot be generated for '%s': no suitable constructor was found.

            Fix: provide at least one public or protected or package-private constructor that can be called from the generated proxy. Private constructors and constructors with unsupported visibility cannot be used for AOP proxy generation.
            """.formatted(typeElement.getQualifiedName()).trim();
    }
}
