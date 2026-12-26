package io.koraframework.openapi.generator;

import org.openapitools.codegen.CodegenConfig;
import org.openapitools.codegen.CodegenModel;
import org.openapitools.codegen.CodegenProperty;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;

final class ModelProperties {

    private ModelProperties() {}

    /**
     * Different properties can get the same member name (created_at and createdAt both become createdAt),
     * so the later ones get a numeric suffix. A name from nameMappings is kept as is. The json name stays in baseName.
     */
    static void deduplicateNames(CodegenModel codegenModel, CodegenConfig codegen) {
        var names = new HashMap<String, String>();
        var used = new HashSet<String>();
        for (var p : codegenModel.allVars) {
            if (codegen.nameMapping().containsKey(p.baseName) && names.putIfAbsent(p.baseName, p.name) == null) {
                used.add(p.name);
            }
        }
        for (var vars : List.of(codegenModel.allVars, codegenModel.vars)) {
            for (var p : vars) {
                if (names.containsKey(p.baseName)) {
                    continue;
                }
                var name = p.name;
                for (int i = 2; !used.add(name); i++) {
                    name = p.name + i;
                }
                names.put(p.baseName, name);
            }
        }
        for (var vars : List.of(codegenModel.vars, codegenModel.allVars, codegenModel.requiredVars, codegenModel.optionalVars,
            codegenModel.readOnlyVars, codegenModel.readWriteVars, codegenModel.parentVars, codegenModel.nonNullableVars)) {
            for (var p : vars) {
                var name = names.get(p.baseName);
                if (name != null && !name.equals(p.name)) {
                    p.name = name;
                    p.getter = codegen.toGetter(name);
                    p.setter = codegen.toSetter(name);
                }
            }
        }
    }

    static CodegenModel reconcileInlineEnums(CodegenModel codegenModel, CodegenModel parentCodegenModel) {
        // This generator uses inline classes to define enums, which breaks when
        // dealing with models that have subTypes. To clean this up, we will analyze
        // the parent and child models, look for enums that match, and remove
        // them from the child models and leave them in the parent.
        // Because the child models extend the parents, the enums will be available via the parent.

        // Only bother with reconciliation if the parent model has enums.
        if (!parentCodegenModel.hasEnums) {
            return codegenModel;
        }

        // Get the properties for the parent and child models
        final List<CodegenProperty> parentModelCodegenProperties = parentCodegenModel.vars;
        List<CodegenProperty> codegenProperties = codegenModel.vars;

        // Iterate over all of the parent model properties
        boolean removedChildEnum = false;
        for (CodegenProperty parentModelCodegenPropery : parentModelCodegenProperties) {
            // Look for enums
            if (parentModelCodegenPropery.isEnum) {
                // Now that we have found an enum in the parent class,
                // and search the child class for the same enum.
                Iterator<CodegenProperty> iterator = codegenProperties.iterator();
                while (iterator.hasNext()) {
                    CodegenProperty codegenProperty = iterator.next();
                    if (codegenProperty.isEnum && codegenProperty.equals(parentModelCodegenPropery)) {
                        // We found an enum in the child class that is
                        // a duplicate of the one in the parent, so remove it.
                        iterator.remove();
                        removedChildEnum = true;
                    }
                }
            }
        }

        if (removedChildEnum) {
            codegenModel.vars = codegenProperties;
        }
        return codegenModel;
    }
}
