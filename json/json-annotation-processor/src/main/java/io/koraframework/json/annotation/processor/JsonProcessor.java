package io.koraframework.json.annotation.processor;

import com.palantir.javapoet.JavaFile;
import io.koraframework.annotation.processor.common.CommonUtils;
import io.koraframework.annotation.processor.common.ComparableTypeMirror;
import io.koraframework.annotation.processor.common.SealedTypeUtils;
import io.koraframework.json.annotation.processor.reader.DelegatingReaderGenerator;
import io.koraframework.json.annotation.processor.reader.EnumReaderGenerator;
import io.koraframework.json.annotation.processor.reader.JsonReaderGenerator;
import io.koraframework.json.annotation.processor.reader.ReaderTypeMetaParser;
import io.koraframework.json.annotation.processor.reader.SealedInterfaceReaderGenerator;
import io.koraframework.json.annotation.processor.writer.DelegatingWriterGenerator;
import io.koraframework.json.annotation.processor.writer.EnumWriterGenerator;
import io.koraframework.json.annotation.processor.writer.JsonWriterGenerator;
import io.koraframework.json.annotation.processor.writer.SealedInterfaceWriterGenerator;
import io.koraframework.json.annotation.processor.writer.WriterTypeMetaParser;

import javax.annotation.processing.ProcessingEnvironment;
import javax.lang.model.element.ElementKind;
import javax.lang.model.element.Modifier;
import javax.lang.model.element.TypeElement;
import javax.lang.model.type.TypeMirror;
import javax.lang.model.util.Elements;
import javax.lang.model.util.Types;
import java.util.Objects;

public class JsonProcessor {
    private final ProcessingEnvironment processingEnv;
    private final Elements elements;
    private final Types types;
    private final ReaderTypeMetaParser readerTypeMetaParser;
    private final WriterTypeMetaParser writerTypeMetaParser;
    private final JsonWriterGenerator writerGenerator;
    private final JsonReaderGenerator readerGenerator;
    private final SealedInterfaceReaderGenerator sealedReaderGenerator;
    private final SealedInterfaceWriterGenerator sealedWriterGenerator;
    private final EnumReaderGenerator enumReaderGenerator;
    private final EnumWriterGenerator enumWriterGenerator;
    private final DelegatingReaderGenerator delegatingReaderGenerator;
    private final DelegatingWriterGenerator delegatingWriterGenerator;

    public JsonProcessor(ProcessingEnvironment processingEnv) {
        this.processingEnv = processingEnv;
        this.elements = processingEnv.getElementUtils();
        this.types = processingEnv.getTypeUtils();
        var knownTypes = new KnownType();
        this.readerTypeMetaParser = new ReaderTypeMetaParser(this.processingEnv, knownTypes);
        this.writerTypeMetaParser = new WriterTypeMetaParser(processingEnv, knownTypes);
        this.writerGenerator = new JsonWriterGenerator(this.processingEnv);
        this.readerGenerator = new JsonReaderGenerator(this.processingEnv);
        this.sealedReaderGenerator = new SealedInterfaceReaderGenerator(this.processingEnv);
        this.sealedWriterGenerator = new SealedInterfaceWriterGenerator(this.processingEnv);
        this.enumReaderGenerator = new EnumReaderGenerator(this.processingEnv.getElementUtils());
        this.enumWriterGenerator = new EnumWriterGenerator(this.processingEnv.getElementUtils());
        this.delegatingReaderGenerator = new DelegatingReaderGenerator(this.processingEnv.getElementUtils());
        this.delegatingWriterGenerator = new DelegatingWriterGenerator(this.processingEnv.getElementUtils());
    }

    public void generateReader(TypeElement jsonElement) {
        var jsonElementType = jsonElement.asType();
        var packageElement = JsonUtils.jsonClassPackage(this.elements, jsonElement);
        var readerClassName = JsonUtils.jsonReaderName(this.types, jsonElementType);
        var readerElement = this.elements.getTypeElement(packageElement + "." + readerClassName);
        if (readerElement != null) {
            return;
        }
        if (jsonElement.getKind() == ElementKind.ENUM) {
            this.generateEnumReader(jsonElement);
            return;
        }
        if (jsonElement.getModifiers().contains(Modifier.SEALED)) {
            this.generateSealedRootReader(jsonElement);
            return;
        }
        if (this.delegatingReaderGenerator.detectReaderFactory(jsonElement) != null) {
            var readerType = this.delegatingReaderGenerator.generate(jsonElement);
            CommonUtils.safeWriteTo(this.processingEnv, JavaFile.builder(packageElement, readerType).build());
            return;
        }
        this.generateDtoReader(jsonElement, jsonElementType);
    }

    private void generateSealedRootReader(TypeElement jsonElement) {
        var packageElement = JsonUtils.jsonClassPackage(this.elements, jsonElement);
        var sealedReaderType = this.sealedReaderGenerator.generateSealedReader(jsonElement);

        var javaFile = JavaFile.builder(packageElement, sealedReaderType).build();
        CommonUtils.safeWriteTo(this.processingEnv, javaFile);
    }

    private void generateEnumReader(TypeElement jsonElement) {
        var packageElement = JsonUtils.jsonClassPackage(this.elements, jsonElement);
        var sealedReaderType = this.enumReaderGenerator.generateForEnum(jsonElement);

        var javaFile = JavaFile.builder(packageElement, sealedReaderType).build();
        CommonUtils.safeWriteTo(this.processingEnv, javaFile);
    }

    private void generateDtoReader(TypeElement typeElement, TypeMirror jsonTypeMirror) {
        var packageElement = JsonUtils.jsonClassPackage(this.elements, typeElement);
        var meta = Objects.requireNonNull(this.readerTypeMetaParser.parse(typeElement, jsonTypeMirror));
        var readerType = Objects.requireNonNull(this.readerGenerator.generate(meta));

        var javaFile = JavaFile.builder(packageElement, readerType).build();
        CommonUtils.safeWriteTo(this.processingEnv, javaFile);
    }

    private void generateEnumWriter(TypeElement jsonElement) {
        var packageElement = JsonUtils.jsonClassPackage(this.elements, jsonElement);
        var enumWriterType = this.enumWriterGenerator.generateEnumWriter(jsonElement);
        var javaFile = JavaFile.builder(packageElement, enumWriterType).build();
        CommonUtils.safeWriteTo(this.processingEnv, javaFile);
    }

    public void generateWriter(TypeElement jsonElement) {
        var wrapper = new ComparableTypeMirror(this.types, jsonElement.asType());
        var packageElement = JsonUtils.jsonClassPackage(this.elements, jsonElement);
        var writerClassName = JsonUtils.jsonWriterName(this.types, wrapper.typeMirror());
        var writerElement = this.elements.getTypeElement(packageElement + "." + writerClassName);
        if (writerElement != null) {
            return;
        }
        if (jsonElement.getKind() == ElementKind.ENUM) {
            this.generateEnumWriter(jsonElement);
            return;
        }
        if (jsonElement.getModifiers().contains(Modifier.SEALED)) {
            this.generateSealedWriter(jsonElement);
            return;
        }
        if (this.delegatingWriterGenerator.detectWriterMethod(jsonElement) != null) {
            var delegatingWriterType = this.delegatingWriterGenerator.generate(jsonElement);
            CommonUtils.safeWriteTo(this.processingEnv, JavaFile.builder(packageElement, delegatingWriterType).build());
            return;
        }
        this.tryGenerateWriter(jsonElement, jsonElement.asType());
    }


    private void generateSealedWriter(TypeElement jsonElement) {
        var packageElement = JsonUtils.jsonClassPackage(this.elements, jsonElement);
        var sealedWriterType = this.sealedWriterGenerator.generateSealedWriter(jsonElement, SealedTypeUtils.collectFinalPermittedSubtypes(types, elements, jsonElement));

        var javaFile = JavaFile.builder(packageElement, sealedWriterType).build();
        CommonUtils.safeWriteTo(this.processingEnv, javaFile);
    }

    private void tryGenerateWriter(TypeElement jsonElement, TypeMirror jsonTypeMirror) {
        var meta = Objects.requireNonNull(this.writerTypeMetaParser.parse(jsonElement, jsonTypeMirror));
        var packageElement = JsonUtils.jsonClassPackage(this.elements, jsonElement);
        var writerType = Objects.requireNonNull(this.writerGenerator.generate(meta));

        var javaFile = JavaFile.builder(packageElement, writerType).build();
        CommonUtils.safeWriteTo(this.processingEnv, javaFile);
    }
}
