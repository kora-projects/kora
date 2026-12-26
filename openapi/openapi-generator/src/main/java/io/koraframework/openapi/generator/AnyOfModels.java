package io.koraframework.openapi.generator;

import io.koraframework.openapi.generator.common.Unions;
import org.openapitools.codegen.CodegenModel;
import org.openapitools.codegen.CodegenProperty;
import org.openapitools.codegen.model.ModelsMap;
import org.openapitools.codegen.utils.ModelUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

final class AnyOfModels {

    private AnyOfModels() {}

    /**
     * An anyOf without a discriminator is valid when at least one member is. With a member that is not an object schema
     * it is a sealed interface, as a oneOf without a discriminator is. Object schemas only make a single class with
     * the properties of every member: a property is required when every member requires it, and a property the members
     * declare with different types keeps a declaration per type.
     */
    static void merge(CodegenModel model, Map<String, ModelsMap> allModels) {
        var composed = model.getComposedSchemas();
        if (model.discriminator != null || !model.oneOf.isEmpty() || composed == null || composed.getAnyOf() == null || composed.getAnyOf().isEmpty()) {
            return;
        }
        var members = new ArrayList<CodegenModel>();
        for (var member : composed.getAnyOf()) {
            var memberModels = member.getRef() == null ? null : allModels.get(ModelUtils.getSimpleRef(member.getRef()));
            var memberModel = memberModels == null ? null : memberModels.getModels().getFirst().getModel();
            if (memberModel == null || memberModel.isEnum || memberModel.isMap || memberModel.isArray || memberModel.isPrimitiveType) {
                model.vendorExtensions.put(Unions.ANY_OF_UNION_EXTENSION, true);
                // members are subtypes, their properties are not the ones of the interface
                model.vars.clear();
                model.allVars.clear();
                model.requiredVars.clear();
                model.optionalVars.clear();
                return;
            }
            members.add(memberModel);
        }
        var declarations = new HashMap<String, List<CodegenProperty>>();
        for (var member : members) {
            for (var property : member.allVars) {
                declarations.computeIfAbsent(property.baseName, k -> new ArrayList<>()).add(property);
            }
        }
        for (var vars : List.of(model.vars, model.allVars)) {
            for (var property : vars) {
                var declared = declarations.get(property.baseName);
                if (declared == null) {
                    // the schema declares the property itself
                    continue;
                }
                property.required = declared.size() == members.size() && declared.stream().allMatch(p -> p.required);
                property.isNullable = declared.stream().anyMatch(p -> p.isNullable);
                var types = new LinkedHashMap<String, CodegenProperty>();
                for (var declaration : declared) {
                    types.putIfAbsent(declaration.dataType, declaration);
                }
                if (types.size() > 1) {
                    property.vendorExtensions.put(Unions.ANY_OF_TYPES_EXTENSION, List.copyOf(types.values()));
                }
            }
        }
        model.requiredVars.clear();
        model.optionalVars.clear();
        for (var property : model.allVars) {
            (property.required ? model.requiredVars : model.optionalVars).add(property);
        }
        model.hasRequired = !model.requiredVars.isEmpty();
    }
}
