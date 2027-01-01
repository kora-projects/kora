package io.koraframework.database.annotation.processor.cassandra;

import com.palantir.javapoet.ClassName;
import io.koraframework.database.annotation.processor.AbstractEntityAnnotationProcessor;
import io.koraframework.database.annotation.processor.entity.DbEntity;

import javax.annotation.processing.ProcessingEnvironment;
import java.io.IOException;

public class CassandraEntityAnnotationProcessor extends AbstractEntityAnnotationProcessor {
    private CassandraEntityGenerator generator;

    @Override
    protected ClassName entityAnnotation() {
        return CassandraTypes.CASSANDRA_ENTITY;
    }

    @Override
    protected String databaseName() {
        return "Cassandra";
    }

    @Override
    public synchronized void init(ProcessingEnvironment processingEnv) {
        super.init(processingEnv);
        this.generator = new CassandraEntityGenerator(processingEnv.getTypeUtils(), processingEnv.getElementUtils(), processingEnv.getFiler());
    }

    @Override
    protected void generateMappers(DbEntity entity) throws IOException {
        this.generator.generateRowMapper(entity);
        this.generator.generateResultSetMapper(entity);
        this.generator.generateListResultSetMapper(entity);
    }
}
