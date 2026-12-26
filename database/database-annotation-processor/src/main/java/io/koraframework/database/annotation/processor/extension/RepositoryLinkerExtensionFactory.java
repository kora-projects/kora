package io.koraframework.database.annotation.processor.extension;


import io.koraframework.database.annotation.processor.common.DbUtils;
import io.koraframework.kora.app.annotation.processor.extension.ExtensionFactory;
import io.koraframework.kora.app.annotation.processor.extension.KoraExtension;

import javax.annotation.processing.ProcessingEnvironment;
import java.util.Optional;

public class RepositoryLinkerExtensionFactory implements ExtensionFactory {
    @Override
    public Optional<KoraExtension> create(ProcessingEnvironment processingEnvironment) {
        var repository = processingEnvironment.getElementUtils().getTypeElement(DbUtils.REPOSITORY_ANNOTATION.canonicalName());
        if (repository == null) {
            return Optional.empty();
        } else {
            return Optional.of(new RepositoryKoraExtension(processingEnvironment));
        }
    }
}
