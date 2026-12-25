package io.koraframework.http.client.symbol.processor

import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.TypeName
import com.squareup.kotlinpoet.ksp.toClassName
import com.squareup.kotlinpoet.ksp.toTypeName
import io.koraframework.http.client.symbol.processor.HttpClientClassNames.httpClientResponseMapper
import io.koraframework.ksp.common.MappingData

internal data class MethodData(
    val declaration: KSFunctionDeclaration,
    val returnType: KSType,
    val responseMapper: MappingData?,
    val codeMappers: List<ResponseCodeMapperData>,
    val parameters: List<Parameter>
) {
    fun responseMapperType() = httpClientResponseMapper.parameterizedBy(returnType.toTypeName())
}

internal data class ResponseCodeMapperData(val code: Int, val type: KSType?, val mapper: KSType?, val assignable: Boolean) {
    fun responseMapperType(returnType: KSType): TypeName {
        if (type != null) {
            val typeName = type.toTypeName().copy(nullable = false)
            return httpClientResponseMapper.parameterizedBy(typeName)
        } else if (mapper != null) {
            if (mapper.declaration is KSClassDeclaration && mapper.declaration.typeParameters.isNotEmpty()) {
                val typeArg = returnType.toTypeName().copy(false)
                return mapper.declaration.let { it as KSClassDeclaration }.toClassName().parameterizedBy(mapper.declaration.typeParameters.map { typeArg })
            }
            return mapper.toTypeName()
        } else {
            val returnTypeName = returnType.toTypeName().copy(nullable = false)
            return httpClientResponseMapper.parameterizedBy(returnTypeName)
        }
    }
}
