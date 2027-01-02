package io.koraframework.s3.client.kora.symbol.processor.gen

import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.FunSpec
import com.squareup.kotlinpoet.ParameterSpec
import com.squareup.kotlinpoet.ParameterizedTypeName.Companion.parameterizedBy
import com.squareup.kotlinpoet.TypeSpec
import com.squareup.kotlinpoet.TypeSpec.Companion.interfaceBuilder
import com.squareup.kotlinpoet.ksp.toTypeName
import io.koraframework.ksp.common.AnnotationUtils.findAnnotation
import io.koraframework.ksp.common.AnnotationUtils.findValueNoDefault
import io.koraframework.ksp.common.CommonClassNames
import io.koraframework.ksp.common.KotlinPoetUtils.controlFlow
import io.koraframework.ksp.common.KspCommonUtils.generated
import io.koraframework.ksp.common.TagUtils.addTag
import io.koraframework.ksp.common.generatedClassName
import io.koraframework.s3.client.kora.symbol.processor.S3ClientUtils
import io.koraframework.s3.client.kora.symbol.processor.S3ClassNames


object ModuleGenerator {
    fun generate(resolver: Resolver, s3client: KSClassDeclaration): TypeSpec {
        val packageName = s3client.packageName.asString()
        val bucketsType = ClassName(packageName, s3client.generatedClassName("BucketsConfig"))
        val clientType = ClassName(packageName, s3client.generatedClassName("S3ClientImpl"))
        val b: TypeSpec.Builder = interfaceBuilder(s3client.generatedClassName("S3Module"))
            .generated(ModuleGenerator::class)
            .addAnnotation(CommonClassNames.module)

        val paths = S3ClientUtils.parseConfigBuckets(s3client)
        if (!paths.isEmpty()) {
            b.addFunction(
                FunSpec.builder("bucketsConfig")
                    .returns(bucketsType)
                    .addParameter("config", CommonClassNames.config)
                    .addStatement("return %T(config)", bucketsType)
                    .build()
            )
        }
        val credsRequired = s3client.getAllFunctions()
            .filter { it.isAbstract }
            .any { S3ClientUtils.credentialsParameter(resolver, it) == null }

        val configType = if (credsRequired)
            S3ClassNames.configWithCreds
        else
            S3ClassNames.config

        val s3ClientAnnotation = s3client.findAnnotation(S3ClassNames.Annotation.client)
        var s3ClientConfigPath = s3ClientAnnotation?.findValueNoDefault<String>("value")

        if (s3ClientConfigPath.isNullOrEmpty()) {
            s3ClientConfigPath = s3client.simpleName.asString()
        }
        val factoryTag = s3ClientAnnotation?.findValueNoDefault<KSType>("factoryTag")
        b.addFunction(
            FunSpec.builder("clientConfig")
                .returns(configType)
                .addParameter("config", CommonClassNames.config)
                .addParameter("mapper", CommonClassNames.configValueMapper.parameterizedBy(configType))
                .addStatement("return mapper.mapOrThrow(config.get(%S))", s3ClientConfigPath)
                .build()
        )
        val clientImpl = FunSpec.builder("clientImpl")
            .returns(clientType)
            .addParameter(clientFactoryParameter(factoryTag))
            .addParameter("clientConfig", configType)
        if (paths.isEmpty()) {
            clientImpl
                .addStatement("return %T(%S, clientFactory, clientConfig)", clientType, s3ClientConfigPath)
        } else {
            clientImpl.addParameter("bucketsConfig", bucketsType)
                .addStatement("return %T(%S, clientFactory, clientConfig, bucketsConfig)", clientType, s3ClientConfigPath)
        }
        b.addFunction(clientImpl.build())

        return b.build()
    }

    private fun clientFactoryParameter(factoryTag: KSType?): ParameterSpec {
        return ParameterSpec.builder("clientFactory", S3ClassNames.clientFactory)
            .addTag(factoryTag?.toTypeName())
            .build()
    }
}
