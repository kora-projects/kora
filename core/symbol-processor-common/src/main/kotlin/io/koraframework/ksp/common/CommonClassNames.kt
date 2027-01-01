package io.koraframework.ksp.common

import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.KSTypeReference
import com.squareup.kotlinpoet.ClassName
import com.squareup.kotlinpoet.MUTABLE_COLLECTION
import com.squareup.kotlinpoet.MUTABLE_ITERABLE
import com.squareup.kotlinpoet.MUTABLE_LIST
import com.squareup.kotlinpoet.MUTABLE_MAP
import com.squareup.kotlinpoet.MUTABLE_SET
import com.squareup.kotlinpoet.MemberName
import com.squareup.kotlinpoet.asClassName
import com.squareup.kotlinpoet.ksp.toClassName
import java.util.*
import java.util.concurrent.*

object CommonClassNames {
    val nullable = ClassName("org.jspecify", "Nullable")
    val publisher = ClassName("org.reactivestreams", "Publisher")
    val mono = ClassName("reactor.core.publisher", "Mono")
    val deferred = ClassName("kotlinx.coroutines", "Deferred")
    val flux = ClassName("reactor.core.publisher", "Flux")
    val flow = ClassName("kotlinx.coroutines.flow", "Flow")
    val list = List::class.asClassName()
    val future = Future::class.asClassName()
    val completableFuture = CompletableFuture::class.asClassName()
    val await = MemberName("kotlinx.coroutines.future", "await")

    val aopAnnotation = ClassName("io.koraframework.common.annotation", "AopAnnotation")
    val aopPropagate = ClassName("io.koraframework.common.annotation", "AopPropagate")
    val aopProxy = ClassName("io.koraframework.common.annotation", "AopProxy")
    val mapping = ClassName("io.koraframework.common.annotation", "Mapping")
    val mappings = ClassName("io.koraframework.common.annotation", "Mapping", "Mappings")
    val namingStrategy = ClassName("io.koraframework.common.annotation", "NamingStrategy")
    val tag = ClassName("io.koraframework.common.annotation", "Tag")
    val tagAny = ClassName("io.koraframework.common.annotation", "Tag", "Any")
    val tagFactory = ClassName("io.koraframework.common.annotation", "Tag", "Factory")
    val conditional = ClassName("io.koraframework.common.annotation", "Conditional")
    val nameConverter = ClassName("io.koraframework.common.naming", "NameConverter")
    val koraApp = ClassName("io.koraframework.common.annotation", "KoraApp")
    val koraSubmodule = ClassName("io.koraframework.common.annotation", "KoraSubmodule")
    val module = ClassName("io.koraframework.common.annotation", "Module")
    val component = ClassName("io.koraframework.common.annotation", "Component")
    val defaultComponent = ClassName("io.koraframework.common.annotation", "DefaultComponent")
    val root = ClassName("io.koraframework.common.annotation", "Root")
    val factoryModule = ClassName("io.koraframework.common.annotation", "FactoryModule")

    val node = ClassName("io.koraframework.application.graph", "Node")
    val lifecycle = ClassName("io.koraframework.application.graph", "Lifecycle")
    val all = ClassName("io.koraframework.application.graph", "All")
    val nodeWithMapper = ClassName("io.koraframework.application.graph", "NodeWithMapper")
    val typeRef = ClassName("io.koraframework.application.graph", "TypeRef")
    val wrapped = ClassName("io.koraframework.application.graph", "Wrapped")
    val promiseOf = ClassName("io.koraframework.application.graph", "PromiseOf")
    val valueOf = ClassName("io.koraframework.application.graph", "ValueOf")
    val applicationGraphDraw = ClassName("io.koraframework.application.graph", "ApplicationGraphDraw")
    val graph = ClassName("io.koraframework.application.graph", "Graph")
    val refreshableGraph = ClassName("io.koraframework.application.graph", "RefreshableGraph")
    val graphInterceptor = ClassName("io.koraframework.application.graph", "GraphInterceptor")
    val graphCondition = ClassName("io.koraframework.application.graph", "GraphCondition")
    val promisedProxy = ClassName("io.koraframework.common", "PromisedProxy")
    val refreshListener = ClassName("io.koraframework.application.graph", "RefreshListener")

    val generated = ClassName("io.koraframework.common.annotation", "Generated")

    val config = ClassName("io.koraframework.config.common", "Config")
    val configValueException = ClassName("io.koraframework.config.common.exception", "ConfigValueException")
    val configValue = ClassName("io.koraframework.config.common", "ConfigValue")
    val configValueMapper = ClassName("io.koraframework.config.common.mapper", "ConfigValueMapper")
    val configMapperAnnotation = ClassName("io.koraframework.config.common.annotation", "ConfigMapper");

    val isNotEmpty = MemberName("kotlin.collections", "isNotEmpty")

    val telemetryConfig = ClassName("io.koraframework.telemetry.common", "TelemetryConfig")
    val meterRegistry = ClassName("io.micrometer.core.instrument", "MeterRegistry")

    fun KSType.isList(): Boolean {
        val className = this.declaration.let {
            if (it is KSClassDeclaration)
                it.toClassName().canonicalName
            else
                this.toString()
        }
        return className == List::class.qualifiedName
            || className == MUTABLE_LIST.canonicalName
            || className == ArrayList::class.qualifiedName
            || className == LinkedList::class.qualifiedName
    }

    fun KSType.isSet(): Boolean {
        val className = this.declaration.let {
            if (it is KSClassDeclaration)
                it.toClassName().canonicalName
            else
                this.toString()
        }
        return className == Set::class.qualifiedName
            || className == MUTABLE_SET.canonicalName
            || className == HashSet::class.qualifiedName
            || className == TreeSet::class.qualifiedName
            || className == SortedSet::class.qualifiedName
            || className == LinkedHashSet::class.qualifiedName
            || className == CopyOnWriteArraySet::class.qualifiedName
            || className == ConcurrentSkipListSet::class.qualifiedName
    }

    fun KSType.isQueue(): Boolean {
        val className = this.declaration.let {
            if (it is KSClassDeclaration)
                it.toClassName().canonicalName
            else
                this.toString()
        }
        return className == Queue::class.qualifiedName
            || className == Deque::class.qualifiedName
    }

    fun KSType.isCollection(): Boolean {
        val className = this.declaration.let {
            if (it is KSClassDeclaration)
                it.toClassName().canonicalName
            else
                this.toString()
        }
        return className == Collection::class.qualifiedName
            || className == MUTABLE_COLLECTION.canonicalName
            || isList()
            || isSet()
            || isQueue()
    }

    fun KSType.isMap(): Boolean {
        val className = this.declaration.let {
            if (it is KSClassDeclaration)
                it.toClassName().canonicalName
            else
                this.toString()
        }
        return className == Map::class.qualifiedName
            || className == MUTABLE_MAP.canonicalName
            || className == HashMap::class.qualifiedName
            || className == TreeMap::class.qualifiedName
            || className == ConcurrentMap::class.qualifiedName
            || className == ConcurrentHashMap::class.qualifiedName
            || className == LinkedHashMap::class.qualifiedName
            || className == SortedMap::class.qualifiedName
            || className == NavigableMap::class.qualifiedName
            || className == ConcurrentSkipListMap::class.qualifiedName
            || className == IdentityHashMap::class.qualifiedName
            || className == WeakHashMap::class.qualifiedName
            || className == EnumMap::class.qualifiedName
    }

    fun KSType.isIterable(): Boolean {
        val className = this.declaration.let {
            if (it is KSClassDeclaration)
                it.toClassName().canonicalName
            else
                this.toString()
        }
        return className == Iterable::class.qualifiedName
            || className == MUTABLE_ITERABLE.canonicalName
            || isCollection()
            || isMap()
    }

    fun KSType.isMono() = declaration is KSClassDeclaration && declaration.qualifiedName!!.asString() == mono.canonicalName
    fun KSType.isFlux() = declaration is KSClassDeclaration && declaration.qualifiedName!!.asString() == flux.canonicalName
    fun KSType.isFlow() = declaration is KSClassDeclaration && declaration.qualifiedName!!.asString() == flow.canonicalName
    fun KSType.isPublisher() = declaration is KSClassDeclaration && declaration.qualifiedName!!.asString() == publisher.canonicalName
    fun KSType.isFuture() = declaration is KSClassDeclaration && (declaration.qualifiedName!!.asString() == future.canonicalName)
    fun KSType.isDeferred() = declaration is KSClassDeclaration && declaration.qualifiedName!!.asString() == deferred.canonicalName

    fun KSType.isCompletionStage(): Boolean {
        declaration.let {
            if (it !is KSClassDeclaration) {
                return false
            }
            val className = it.toClassName()
            return className.canonicalName == CompletionStage::class.qualifiedName
                || className.canonicalName == CompletableFuture::class.qualifiedName
        }
    }

    fun KSTypeReference.isVoid(): Boolean {
        val typeAsStr = resolve().declaration.let{ if (it is KSClassDeclaration) it.toClassName() else null}?.canonicalName
        return Void::class.qualifiedName == typeAsStr || "void" == typeAsStr || Unit::class.qualifiedName == typeAsStr
    }

    fun KSTypeReference.isDeferred(): Boolean {
        val typeAsStr = resolve().declaration.let{ if (it is KSClassDeclaration) it.toClassName() else null}?.canonicalName
        return typeAsStr == deferred.canonicalName
    }
}
