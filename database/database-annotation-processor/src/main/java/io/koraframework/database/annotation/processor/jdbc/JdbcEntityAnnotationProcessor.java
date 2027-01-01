package io.koraframework.database.annotation.processor.jdbc;

import com.palantir.javapoet.ClassName;
import io.koraframework.database.annotation.processor.AbstractEntityAnnotationProcessor;
import io.koraframework.database.annotation.processor.entity.DbEntity;

import javax.annotation.processing.ProcessingEnvironment;
import java.io.IOException;

public class JdbcEntityAnnotationProcessor extends AbstractEntityAnnotationProcessor {
    private JdbcEntityGenerator generator;

    @Override
    protected ClassName entityAnnotation() {
        return JdbcTypes.JDBC_ENTITY;
    }

    @Override
    protected String databaseName() {
        return "JDBC";
    }

    @Override
    public synchronized void init(ProcessingEnvironment processingEnv) {
        super.init(processingEnv);
        this.generator = new JdbcEntityGenerator(processingEnv.getTypeUtils(), processingEnv.getElementUtils(), processingEnv.getFiler());
    }

    @Override
    protected void generateMappers(DbEntity entity) throws IOException {
        this.generator.generateRowMapper(entity);
        this.generator.generateListResultSetMapper(entity);
        this.generator.generateResultSetMapper(entity);
    }
}
