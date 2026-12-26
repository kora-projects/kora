package io.koraframework.json.ksp.reader

import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.squareup.kotlinpoet.*
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.ksp.toClassName
import io.koraframework.json.ksp.common.JsonTypes
import io.koraframework.json.ksp.common.detectEnumValue
import io.koraframework.json.ksp.common.jsonReaderName
import io.koraframework.ksp.common.KspCommonUtils.addOriginatingKSFile
import io.koraframework.ksp.common.KspCommonUtils.generated
import io.koraframework.ksp.common.KspCommonUtils.toTypeName

class EnumJsonReaderGenerator {
    fun generateEnumReader(jsonClassDeclaration: KSClassDeclaration): TypeSpec {
        val className = jsonClassDeclaration.toClassName()
        val typeName = jsonClassDeclaration.toTypeName()
        val enumType = jsonClassDeclaration.detectEnumValue()

        val typeBuilder = TypeSpec.classBuilder(jsonClassDeclaration.jsonReaderName())
            .generated(JsonReaderGenerator::class)
            .primaryConstructor(FunSpec.constructorBuilder()
                .addParameter("valueReader", JsonTypes.jsonReader.parameterizedBy(enumType.type))
                .build()
            )
            .addSuperinterface(
                JsonTypes.jsonReader.parameterizedBy(typeName),
                CodeBlock.of("%T(%T.values(), %T::%N, valueReader)", JsonTypes.enumJsonReader, className, className, enumType.accessor)
            )
            .addOriginatingKSFile(jsonClassDeclaration)
        return typeBuilder.build()
    }
}
