package io.koraframework.ksp.common

import com.google.devtools.ksp.isInternal
import com.google.devtools.ksp.isProtected
import com.google.devtools.ksp.isPublic
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.*
import com.squareup.kotlinpoet.AnnotationSpec
import com.squareup.kotlinpoet.CodeBlock
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.KModifier
import com.squareup.kotlinpoet.ParameterSpec
import com.squareup.kotlinpoet.TypeSpec
import com.squareup.kotlinpoet.joinToCode
import com.squareup.kotlinpoet.ksp.toAnnotationSpec
import com.squareup.kotlinpoet.ksp.toClassName
import com.squareup.kotlinpoet.ksp.toTypeName
import com.squareup.kotlinpoet.ksp.toTypeVariableName
import io.koraframework.ksp.common.AnnotationUtils.isAnnotationPresent
import io.koraframework.ksp.common.CommonClassNames.aopAnnotation
import io.koraframework.ksp.common.CommonClassNames.aopPropagate
import io.koraframework.ksp.common.FunctionUtils.isVoid
import io.koraframework.ksp.common.KspCommonUtils.addOriginatingKSFile
import io.koraframework.ksp.common.KspCommonUtils.resolveToUnderlying

object CommonAopUtils {

    fun KSClassDeclaration.extendsKeepAop(newName: String, resolver: Resolver): TypeSpec.Builder {
        return extendsKeepAopInternal(newName, resolver, false)
    }

    fun KSClassDeclaration.extendsKeepAopAll(newName: String, resolver: Resolver): TypeSpec.Builder {
        return extendsKeepAopInternal(newName, resolver, true)
    }

    private fun KSClassDeclaration.extendsKeepAopInternal(newName: String, resolver: Resolver, allMethods: Boolean): TypeSpec.Builder {
        val type = this
        val b: TypeSpec.Builder = TypeSpec.classBuilder(newName)
            .addOriginatingKSFile(type)
        if (type.classKind == ClassKind.INTERFACE) {
            b.addSuperinterface(type.toClassName())
        } else {
            b.superclass(type.toClassName())
        }

        var hasAop = hasAopAnnotation(type)
        val methods = if (allMethods)
            findAllMethods(type) { f -> f.isAopOverridable() }
        else
            findMethods(type) { f -> f.isAopOverridable() }

        for (method in methods) {
            var isMethodAop = hasAopAnnotation(method)

            for (parameter in method.parameters) {
                if (hasAopAnnotation(parameter)) {
                    isMethodAop = true
                }
            }

            if (isMethodAop && !method.isAbstract) {
                val superParameters = method.parameters.map { p -> CodeBlock.of("%N", p.name!!.asString()) }.joinToCode()

                val call = if (method.isVoid()) "super.%N(%L)" else "return super.%N(%L)"
                b.addFunction(
                    method.overridingKeepAop(resolver)
                        .addCode(call, method.simpleName.asString(), superParameters)
                        .build()
                )
            }

            if (!hasAop) {
                hasAop = isMethodAop
            }
        }

        if (hasAop) {
            b.addModifiers(KModifier.OPEN)
        } else {
            b.addModifiers(KModifier.FINAL)
        }

        for (annotationMirror in type.annotations) {
            val resolvedAnnotation = annotationMirror.annotationType.resolveToUnderlying()
            if (isAopAnnotation(annotationMirror)
                || isAopPropagate(annotationMirror)
                || CommonClassNames.mapping == resolvedAnnotation.toClassName()
                || CommonClassNames.mappings == resolvedAnnotation.toClassName()) {
                b.addAnnotation(annotationMirror.toAnnotationSpec())
            }
        }
        return b
    }

    fun KSFunctionDeclaration.overridingKeepAop(resolver: Resolver): FunSpec.Builder {
        val funDeclaration = this
        val funBuilder = FunSpec.builder(funDeclaration.simpleName.asString())
        if (funDeclaration.modifiers.contains(Modifier.SUSPEND)) {
            funBuilder.addModifiers(KModifier.SUSPEND)
        }
        if (funDeclaration.modifiers.contains(Modifier.PROTECTED)) {
            funBuilder.addModifiers(KModifier.PROTECTED)
        }
        if (funDeclaration.isInternal()) {
            funBuilder.addModifiers(KModifier.INTERNAL)
        }
        if (funDeclaration.modifiers.contains(Modifier.PUBLIC)) {
            funBuilder.addModifiers(KModifier.PUBLIC)
        }

        for (typeParameter in funDeclaration.typeParameters) {
            funBuilder.addTypeVariable(typeParameter.toTypeVariableName())
        }
        funBuilder.addModifiers(KModifier.OVERRIDE)
        if (funDeclaration.annotations.any { it.shortName.asString() == "Deprecated" }) {
            funBuilder.addAnnotation(AnnotationSpec.builder(Suppress::class).addMember("%S", "OVERRIDE_DEPRECATION").build())
        }
        for (annotation in funDeclaration.annotations) {
            if (isAopAnnotation(annotation) || isAopPropagate(annotation)) {
                funBuilder.addAnnotation(annotation.toAnnotationSpec())
            }
        }
        val returnType = funDeclaration.returnType!!.resolve()
        if (returnType != resolver.builtIns.unitType) {
            funBuilder.returns(returnType.toTypeName())
        }
        for (parameter in funDeclaration.parameters) {
            val parameterType = parameter.type
            val name = parameter.name!!.asString()
            val pb = ParameterSpec.builder(name, parameterType.toTypeName())
            if (parameter.isVararg) {
                pb.addModifiers(KModifier.VARARG)
            }
            for (annotation in parameter.annotations) {
                val resolvedAnnotation = annotation.annotationType.resolveToUnderlying()
                if (isAopAnnotation(resolvedAnnotation)
                    || isAopPropagate(resolvedAnnotation)
                    || CommonClassNames.tag == resolvedAnnotation.toClassName()
                    || CommonClassNames.mapping == resolvedAnnotation.toClassName()
                    || CommonClassNames.mappings == resolvedAnnotation.toClassName()
                    || resolvedAnnotation.declaration.packageName.asString().endsWith(".Nonnull")
                    || resolvedAnnotation.declaration.packageName.asString().endsWith(".NotNull")
                ) {
                    pb.addAnnotation(annotation.toAnnotationSpec())
                }
            }
            funBuilder.addParameter(pb.build())
        }

        return funBuilder
    }

    fun hasAopAnnotations(ksAnnotated: KSAnnotated): Boolean {
        if (hasAopAnnotation(ksAnnotated)) {
            return true
        }
        val methods = findMethods(ksAnnotated) { f -> f.isAopOverridable() }
        for (method in methods) {
            if (hasAopAnnotation(method)) {
                return true
            }
            for (parameter in method.parameters) {
                if (hasAopAnnotation(parameter)) {
                    return true
                }
            }
        }
        return false
    }

    // internal members from a library are invisible to the generated subclass, so only this module's ones count
    private fun KSFunctionDeclaration.isAopOverridable() = isPublic() || isProtected() || (isInternal() && origin != Origin.KOTLIN_LIB)

    fun hasAopAnnotation(e: KSAnnotated): Boolean {
        return e.annotations.any { isAopAnnotation(it) }
    }

    fun isAopAnnotation(annotation: KSAnnotation): Boolean {
        return annotation.annotationType.resolveToUnderlying().declaration.isAnnotationPresent(aopAnnotation)
    }

    fun isAopAnnotation(annotation: KSType): Boolean {
        return annotation.declaration.isAnnotationPresent(aopAnnotation)
    }

    fun isAopPropagate(annotation: KSAnnotation): Boolean {
        return annotation.annotationType.resolveToUnderlying().declaration.isAnnotationPresent(aopPropagate)
    }

    fun isAopPropagate(annotation: KSType): Boolean {
        return annotation.declaration.isAnnotationPresent(aopPropagate)
    }
}
