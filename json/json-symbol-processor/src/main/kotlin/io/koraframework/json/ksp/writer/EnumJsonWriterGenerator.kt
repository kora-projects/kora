package io.koraframework.json.ksp.writer

import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.squareup.kotlinpoet.*
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.ksp.toClassName
import io.koraframework.json.ksp.common.JsonTypes
import io.koraframework.json.ksp.common.detectEnumValue
import io.koraframework.json.ksp.common.jsonWriterName
import io.koraframework.ksp.common.KspCommonUtils.addOriginatingKSFile
import io.koraframework.ksp.common.KspCommonUtils.generated
import io.koraframework.ksp.common.KspCommonUtils.toTypeName

class EnumJsonWriterGenerator {
    fun generateEnumWriter(jsonClassDeclaration: KSClassDeclaration): TypeSpec {
        val className = jsonClassDeclaration.toClassName()
        val typeName = jsonClassDeclaration.toTypeName()
        val enumType = jsonClassDeclaration.detectEnumValue()

        val typeBuilder = TypeSpec.classBuilder(jsonClassDeclaration.jsonWriterName())
            .generated(JsonWriterGenerator::class)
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
}
