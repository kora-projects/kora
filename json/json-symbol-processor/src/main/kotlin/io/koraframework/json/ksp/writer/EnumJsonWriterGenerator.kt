package io.koraframework.json.ksp.writer

import com.google.devtools.ksp.isPublic
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSPropertyDeclaration
import com.squareup.kotlinpoet.*
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.ksp.toClassName
import com.squareup.kotlinpoet.ksp.toTypeName
import io.koraframework.json.ksp.JsonTypes
import io.koraframework.json.ksp.jsonWriterName
import io.koraframework.ksp.common.AnnotationUtils.isAnnotationPresent
import io.koraframework.ksp.common.KspCommonUtils.addOriginatingKSFile
import io.koraframework.ksp.common.KspCommonUtils.generated
import io.koraframework.ksp.common.KspCommonUtils.internalIfNeeded
import io.koraframework.ksp.common.KspCommonUtils.toTypeName
import io.koraframework.ksp.common.exception.ProcessingErrorException

class EnumJsonWriterGenerator {
    fun generateEnumWriter(jsonClassDeclaration: KSClassDeclaration): TypeSpec {
        val className = jsonClassDeclaration.toClassName()
        val typeName = jsonClassDeclaration.toTypeName()
        val enumType = detectValueType(jsonClassDeclaration)
        rejectIgnoredWriterMethods(jsonClassDeclaration, enumType)

        val typeBuilder = TypeSpec.classBuilder(jsonClassDeclaration.jsonWriterName())
            .generated(JsonWriterGenerator::class)
            .internalIfNeeded(jsonClassDeclaration)
            .primaryConstructor(
                FunSpec.constructorBuilder()
                    .addParameter("valueWriter", JsonTypes.jsonWriter.parameterizedBy(enumType.type))
                    .build()
            )
            .addSuperinterface(
                JsonTypes.jsonWriter.parameterizedBy(typeName),
                CodeBlock.of("%T(%T.values(), %T::%N, valueWriter)", JsonTypes.enumJsonWriter, className, className, enumType.accessor)
            )
            .addOriginatingKSFile(jsonClassDeclaration)
        return typeBuilder.build()
    }


    data class EnumValue(val type: TypeName, val accessor: String)

    fun detectValueType(typeElement: KSClassDeclaration): EnumValue {
        for (function in typeElement.getAllFunctions()) {
            if (function.isPublic() && function.parameters.isEmpty() && function.isAnnotationPresent(JsonTypes.json)) {
                val typeName = function.returnType!!.toTypeName()
                return EnumValue(typeName, function.simpleName.asString())
            }
        }
        val typeName = String::class.asTypeName()
        return EnumValue(typeName, "toString")
    }

    private fun rejectIgnoredWriterMethods(typeElement: KSClassDeclaration, enumValue: EnumValue) {
        val ownMembers = typeElement.declarations
            .filterNot { it is KSFunctionDeclaration && it.parameters.isEmpty() && it.simpleName.asString() == enumValue.accessor }
        val companionMembers = typeElement.declarations
            .filterIsInstance<KSClassDeclaration>()
            .filter { it.isCompanionObject }
            .flatMap { it.declarations }
        val ignored = (ownMembers + companionMembers).firstOrNull {
            when (it) {
                is KSFunctionDeclaration -> it.isAnnotationPresent(JsonTypes.jsonWriterAnnotation)
                is KSPropertyDeclaration -> it.getter?.isAnnotationPresent(JsonTypes.jsonWriterAnnotation) == true
                else -> false
            }
        } ?: return
        val enumHasWriter = typeElement.isAnnotationPresent(JsonTypes.json) || typeElement.isAnnotationPresent(JsonTypes.jsonWriterAnnotation)
        throw ProcessingErrorException(
            """
            @JsonWriter can't be used on a function or a property of an enum:
              ${ignored.qualifiedName?.asString()}

            Problem:
              The JSON value of an enum comes from its function annotated with @Json, or from toString() when there is none.
              This enum would be written as the result of ${enumValue.accessor}(), and @JsonWriter would be ignored.

            Hint:
              @Json on a function defines the value for both writing and reading. If the companion object has a @JsonReader factory method, reading goes through that method.

            Fix:
              Remove @JsonWriter and annotate a public function without parameters that returns the JSON value with @Json. It has to be a function of the enum itself, not a property and not a function of the companion object.
              ${if (enumHasWriter) "" else "Annotate the enum itself with @Json too, otherwise no JsonWriter is generated for it."}
            """.trimIndent().trimEnd(),
            ignored
        )
    }
}
