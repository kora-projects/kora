package io.koraframework.openapi.generator;

import com.google.common.base.Strings;
import com.google.common.collect.ImmutableMap;
import com.palantir.javapoet.JavaFile;
import com.samskivert.mustache.Mustache;
import com.squareup.kotlinpoet.FileSpec;
import io.koraframework.openapi.generator.common.AbstractGenerator;
import io.koraframework.openapi.generator.common.CodegenParams;
import io.koraframework.openapi.generator.common.FormParts;
import io.koraframework.openapi.generator.common.MediaTypes;
import io.koraframework.openapi.generator.common.ModelHierarchy;
import io.koraframework.openapi.generator.common.SecurityData;
import io.koraframework.openapi.generator.common.Unions;
import io.koraframework.openapi.generator.javagen.*;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.examples.Example;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.parameters.Parameter;
import io.swagger.v3.oas.models.parameters.RequestBody;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.servers.Server;
import org.apache.commons.lang3.StringUtils;
import org.openapitools.codegen.*;
import org.openapitools.codegen.meta.features.*;
import org.openapitools.codegen.model.EnumVarMap;
import org.openapitools.codegen.model.ModelMap;
import org.openapitools.codegen.model.ModelsMap;
import org.openapitools.codegen.model.OperationsMap;
import org.openapitools.codegen.utils.CamelizeOption;
import org.openapitools.codegen.utils.ModelUtils;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.File;
import java.util.*;
import java.util.stream.Collectors;

import static org.openapitools.codegen.utils.ModelUtils.getSchemaItems;
import static org.openapitools.codegen.utils.StringUtils.camelize;
import static org.openapitools.codegen.utils.StringUtils.escape;

@SuppressWarnings({"rawtypes", "unchecked"})
public class KoraCodegen extends DefaultCodegen {

    private static final Logger LOGGER = LoggerFactory.getLogger(KoraCodegen.class);
    // a record component can't be named after a no-arg method of Object
    private static final Set<String> JAVA_RECORD_COMPONENT_ILLEGAL_NAMES = Set.of("clone", "finalize", "getClass", "hashCode", "notify", "notifyAll", "toString", "wait");

    @Override
    public String getName() {
        return "kora";
    }

    private CodegenParams params;
    private final Map<String, ModelsMap> models = new HashMap<>();
    private final Map<String, OperationsMap> operationsByClassName = new HashMap<>();
    private final SecurityData security = new SecurityData();
    private final EnumVarNames enumVarNames = new EnumVarNames(specialCharReplacements);
    private final FormPartConverters formPartConverters = new FormPartConverters();
    private OperationNames operationNames;
    private GeneratedFiles generatedFiles;

    public KoraCodegen() {
        super();
        apiPackage = "org.openapitools.api";
        modelPackage = "org.openapitools.model";

        modifyFeatureSet(features -> features
            .wireFormatFeatures(EnumSet.of(WireFormatFeature.JSON))
            .securityFeatures(EnumSet.of(SecurityFeature.ApiKey, SecurityFeature.BasicAuth, SecurityFeature.BearerToken, SecurityFeature.OAuth2_AuthorizationCode))
            .excludeGlobalFeatures(
                GlobalFeature.XMLStructureDefinitions,
                GlobalFeature.Callbacks,
                GlobalFeature.LinkObjects,
                GlobalFeature.ParameterStyling
            )
            .excludeSchemaSupportFeatures(SchemaSupportFeature.Polymorphism)
            .includeClientModificationFeatures(ClientModificationFeature.BasePath)
        );

        supportsInheritance = false;
        hideGenerationTimestamp = true;

        cliOptions.add(new CliOption(CodegenConstants.INVOKER_PACKAGE, CodegenConstants.INVOKER_PACKAGE_DESC));
        cliOptions.add(new CliOption(CodegenConstants.MODEL_PACKAGE, CodegenConstants.MODEL_PACKAGE_DESC));
        cliOptions.add(new CliOption(CodegenConstants.API_PACKAGE, CodegenConstants.API_PACKAGE_DESC));
        cliOptions.add(new CliOption(CodegenConstants.API_PACKAGE, CodegenConstants.API_PACKAGE_DESC));
        cliOptions.addAll(CodegenParams.cliOptions());
    }

    @Override
    public void processOpts() {
        super.processOpts();
        useKoraNormalizer();
        params = CodegenParams.parse(additionalProperties);
        operationNames = new OperationNames(this, params.codegenMode);
        // operations are grouped by sanitizeTag(tag), so the options keyed by tag name are looked up by the same key
        params.clientTags = sanitizeTagKeys(params.clientTags);
        params.extensions = new CodegenParams.GeneratorExtensions(params.extensions.global(), sanitizeTagKeys(params.extensions.tags()), params.extensions.operations());
        params.validateClientConfig(inputSpec);
        generatedFiles = new GeneratedFiles(this, params);
        generatedFiles.addTemplates();
        embeddedTemplateDir = templateDir = "openapi/templates/kora";
        languageSpecificPrimitives = new HashSet<>(params.codegenMode.isJava() ? LanguageWords.JAVA_PRIMITIVES : LanguageWords.KOTLIN_PRIMITIVES);
        setReservedWordsLowerCase(LanguageWords.reservedWords(params.codegenMode.isJava()));

        if (!additionalProperties.containsKey(CodegenConstants.MODEL_PACKAGE)) {
            additionalProperties.put(CodegenConstants.MODEL_PACKAGE, modelPackage);
        }

        if (!additionalProperties.containsKey(CodegenConstants.API_PACKAGE)) {
            additionalProperties.put(CodegenConstants.API_PACKAGE, apiPackage);
        }

        this.sanitizeConfig();
    }

    @Override
    public Map<String, ModelsMap> postProcessAllModels(Map<String, ModelsMap> objs) {
        objs = super.postProcessAllModels(objs);
        objs = updateAllModels(objs);
        for (var obj : objs.values()) {
            AnyOfModels.merge(obj.getModels().getFirst().getModel(), objs);
        }
        for (var obj : objs.values()) {
            var model = (Map<String, Object>) obj;
            var models = (List<Map<String, Object>>) model.get("models");
            var codegenModel = (CodegenModel) models.get(0).get("model");
            var additionalConstructor = codegenModel.getHasVars()
                && !codegenModel.getVars().isEmpty()
                && !codegenModel.getAllVars().isEmpty()
                && codegenModel.getAllVars().size() != codegenModel.getRequiredVars().size();
            for (var requiredVar : codegenModel.requiredVars) {
                // discriminator is somehow present in both optional and required vars, so we should clean it up
                codegenModel.optionalVars.removeIf(p -> Objects.equals(p.name, requiredVar.name));
                if (codegenModel.parentModel != null && codegenModel.parentModel.discriminator != null) {
                    if (Objects.equals(requiredVar.name, codegenModel.parentModel.discriminator.getPropertyName())) {
                        requiredVar.isOverridden = true;
                    }
                }
            }
            model.put("additionalConstructor", additionalConstructor);
        }

        this.models.putAll(objs);
        return objs;
    }

    private void sanitizeConfig() {
        // Sanitize any config options here. We also have to update the additionalProperties because
        // the whole additionalProperties object is injected into the main object passed to the mustache layer

        this.setApiPackage(sanitizePackageName(apiPackage));
        if (additionalProperties.containsKey(CodegenConstants.API_PACKAGE)) {
            this.additionalProperties.put(CodegenConstants.API_PACKAGE, apiPackage);
        }

        this.setModelPackage(sanitizePackageName(modelPackage));
        if (additionalProperties.containsKey(CodegenConstants.MODEL_PACKAGE)) {
            this.additionalProperties.put(CodegenConstants.MODEL_PACKAGE, modelPackage);
        }
    }

    @Override
    public String escapeReservedWord(String name) {
        if (this.reservedWordsMappings().containsKey(name)) {
            return this.reservedWordsMappings().get(name);
        }
        return "_" + name;
    }

    @Override
    public String apiFileFolder() {
        return (outputFolder + File.separator + apiPackage().replace('.', File.separatorChar)).replace('/', File.separatorChar);
    }

    @Override
    public String apiTestFileFolder() {
        return (outputFolder + File.separator + apiPackage().replace('.', File.separatorChar)).replace('/', File.separatorChar);
    }

    @Override
    public String modelTestFileFolder() {
        return (outputFolder + File.separator + modelPackage().replace('.', File.separatorChar)).replace('/', File.separatorChar);
    }

    @Override
    public String modelFileFolder() {
        return (outputFolder + File.separator + modelPackage().replace('.', File.separatorChar)).replace('/', File.separatorChar);
    }

    @Override
    public String apiDocFileFolder() {
        return outputFolder.replace('/', File.separatorChar);
    }

    @Override
    public String modelDocFileFolder() {
        return outputFolder.replace('/', File.separatorChar);
    }

    @Override
    public String toModelDocFilename(String name) {
        return toModelName(name);
    }

    @Override
    public String toModelTestFilename(String name) {
        return toModelName(name) + "Test";
    }

    @Override
    public String toVarName(String name) {
        if (nameMapping.containsKey(name)) {
            name = nameMapping.get(name);
        }

        // sanitize name
        name = sanitizeName(name, "\\W-[\\$]"); // FIXME: a parameter should not be assigned. Also declare the methods parameters as 'final'.

        if (name.toLowerCase(Locale.ROOT).matches("^_*class$")) {
            return "propertyClass";
        }

        if ("_".equals(name)) {
            name = "_u";
        }

        // numbers are not allowed at the beginning
        if (name.matches("^\\d.*")) {
            name = "_" + name;
        }

        // if it's all uppper case, do nothing
        if (name.matches("^[A-Z0-9_]*$")) {
            return name;
        }

        if (startsWithTwoUppercaseLetters(name)) {
            name = name.substring(0, 2).toLowerCase(Locale.ROOT) + name.substring(2);
        }

        // If name contains special chars -> replace them.
        if (name.chars().anyMatch(character -> specialCharReplacements.keySet().contains("" + ((char) character)))) {
            var allowedCharacters = new ArrayList<String>();
            allowedCharacters.add("_");
            allowedCharacters.add("$");
            name = escape(name, specialCharReplacements, allowedCharacters, "_");
        }

        // camelize (lower first character) the variable name
        // pet_id => petId
        name = camelize(name, CamelizeOption.LOWERCASE_FIRST_CHAR);

        // for reserved word or word starting with number, append _
        if (isReservedWord(name) || name.matches("^\\d.*") || params != null && params.codegenMode.isJava() && JAVA_RECORD_COMPONENT_ILLEGAL_NAMES.contains(name)) {
            name = escapeReservedWord(name);
        }

        return name;
    }

    private boolean startsWithTwoUppercaseLetters(String name) {
        boolean startsWithTwoUppercaseLetters = false;
        if (name.length() > 1) {
            startsWithTwoUppercaseLetters = name.substring(0, 2).equals(name.substring(0, 2).toUpperCase(Locale.ROOT));
        }
        return startsWithTwoUppercaseLetters;
    }

    @Override
    public String toParamName(String name) {
        // to avoid conflicts with 'callback' parameter for async call
        if ("callback".equals(name)) {
            return "paramCallback";
        }

        // should be the same as variable name
        return toVarName(name);
    }

    @Override
    public String toModelName(final String name) {
        // We need to check if import-mapping has a different model for this class, so we use it
        // instead of the auto-generated one.
        if (importMapping.containsKey(name)) {
            return importMapping.get(name);
        }

        var nameWithPrefixSuffix = sanitizeName(name);
        if (!StringUtils.isEmpty(modelNamePrefix)) {
            // add '_' so that model name can be camelized correctly
            nameWithPrefixSuffix = modelNamePrefix + "_" + nameWithPrefixSuffix;
        }

        if (!StringUtils.isEmpty(modelNameSuffix)) {
            // add '_' so that model name can be camelized correctly
            nameWithPrefixSuffix = nameWithPrefixSuffix + "_" + modelNameSuffix;
        }

        // camelize the model name
        // phone_number => PhoneNumber
        final var camelizedName = camelize(nameWithPrefixSuffix);

        // model name cannot use reserved keyword, e.g. return
        if (isReservedWord(camelizedName)) {
            final String modelName = "Model" + camelizedName;
//            LOGGER.warn("{} (reserved word) cannot be used as model name. Renamed to {}", camelizedName, modelName);
            return modelName;
        }

        // model name starts with number
        if (camelizedName.matches("^\\d.*")) {
            final String modelName = "Model" + camelizedName; // e.g. 200Response => Model200Response (after camelize)
//            LOGGER.warn("{} (model name starts with number) cannot be used as model name. Renamed to {}", name,
//                modelName);
            return modelName;
        }

        return camelizedName;
    }

    @Override
    public String toModelFilename(String name) {
        // should be the same as the model name
        return toModelName(name);
    }

    @Override
    public String getTypeDeclaration(Schema p) {
        var schema = ModelUtils.unaliasSchema(this.openAPI, p, importMapping);
        var target = ModelUtils.isGenerateAliasAsModel() ? p : schema;
        if (ModelUtils.isArraySchema(target)) {
            var items = getSchemaItems(schema);
            return getSchemaType(target) + "<" + getTypeDeclaration(items) + ">";
        } else if (ModelUtils.isMapSchema(target)) {
            // Note: ModelUtils.isMapSchema(p) returns true when p is a composed schema that also defines
            // additionalproperties: true
            var inner = ModelUtils.getAdditionalProperties(target);
            if (inner == null) {
                LOGGER.error("`{}` (map property) does not have a proper inner type defined. Default to type:string", p.getName());
                inner = new StringSchema().description("TODO default missing map inner type to string");
                p.setAdditionalProperties(inner);
            }
            return getSchemaType(target) + "<String, " + getTypeDeclaration(inner) + ">";
        }
        return super.getTypeDeclaration(target);
    }

    /**
     * Same as original, but have different mapping for Map of String to T
     */
    public String getTypeDeclarationAndProp(Schema p, CodegenProperty property) {
        var schema = ModelUtils.unaliasSchema(this.openAPI, p, importMapping);
        var target = ModelUtils.isGenerateAliasAsModel() ? p : schema;
        if (ModelUtils.isMapSchema(target)) {
            // Note: ModelUtils.isMapSchema(p) returns true when p is a composed schema that also defines
            // additionalproperties: true
            var inner = ModelUtils.getAdditionalProperties(target);
            if (inner == null) {
                LOGGER.error("`{}` (map property) does not have a proper inner type defined. Default to type:string", p.getName());
                inner = new StringSchema().description("TODO default missing map inner type to string");
                p.setAdditionalProperties(inner);
            }

            if (params.codegenMode.isKotlin() && property.isNullable) {
                if (property.required) {
                    return getSchemaType(target) + "<String, io.koraframework.json.common.JsonNullable<" + getTypeDeclaration(inner) + ">>";
                } else {
                    return getSchemaType(target) + "<String, io.koraframework.json.common.JsonNullable<" + getTypeDeclaration(inner) + ">>?";
                }
            } else if (property.isNullable && !property.required) {
                return getSchemaType(target) + "<String, io.koraframework.json.common.JsonNullable<" + getTypeDeclaration(inner) + ">>";
            } else {
                return getSchemaType(target) + "<String, " + getTypeDeclaration(inner) + ">";
            }
        }

        return super.getTypeDeclaration(target);
    }

    @Override
    public CodegenProperty fromProperty(String name, Schema p, boolean required, boolean schemaIsFromAdditionalProperties) {
        var property = super.fromProperty(name, p, required, schemaIsFromAdditionalProperties);
        var schema = ModelUtils.unaliasSchema(this.openAPI, p, importMapping);
        var target = ModelUtils.isGenerateAliasAsModel() ? p : schema;
        if (ModelUtils.isMapSchema(target)) {
            var dataType = getTypeDeclarationAndProp(p, property);
            property.dataType = dataType;
            if (!property.isEnum) {
                property.datatypeWithEnum = property.dataType;
            }
        }
        return property;
    }

    @Override
    public String toDefaultValue(Schema originalSchema) {
        return new DefaultValues(this, openAPI, params.codegenMode.isKotlin()).render(originalSchema);
    }

    @Override
    public String toDefaultParameterValue(final Schema<?> schema) {
        // a $ref schema keeps its default in the referenced component
        var resolved = ModelUtils.getReferencedSchema(this.openAPI, schema);
        if (resolved == null || resolved.getDefault() == null) {
            return null;
        }
        return toDefaultValue(schema);
    }

    /**
     * Return the example value of the parameter. Overrides the
     * setParameterExampleValue(CodegenParameter, Parameter) method in
     * DefaultCodegen to always call setParameterExampleValue(CodegenParameter)
     * in this class, which adds single quotes around strings from the
     * x-example property.
     *
     * @param codegenParameter Codegen parameter
     * @param parameter        Parameter
     */
    @Override
    public void setParameterExampleValue(CodegenParameter codegenParameter, Parameter parameter) {
        if (parameter.getExample() != null) {
            codegenParameter.example = parameter.getExample().toString();
        }

        if (parameter.getExamples() != null && !parameter.getExamples().isEmpty()) {
            Example example = parameter.getExamples().values().iterator().next();
            if (example.getValue() != null) {
                codegenParameter.example = example.getValue().toString();
            }
        }

        var schema = parameter.getSchema();
        if (schema != null && schema.getExample() != null) {
            codegenParameter.example = schema.getExample().toString();
        }

        setParameterExampleValue(codegenParameter);
    }

    /**
     * Return the example value of the parameter. Overrides the parent method in DefaultCodegen
     * to not set examples on complex models, as they don't compile properly.
     *
     * @param codegenParameter Codegen parameter
     * @param requestBody      Request body
     */
    @Override
    public void setParameterExampleValue(CodegenParameter codegenParameter, RequestBody requestBody) {
        var isModel = (codegenParameter.isModel || (codegenParameter.isContainer && codegenParameter.getItems().isModel));

        var content = requestBody.getContent();

        if (content.size() > 1) {
            // @see ModelUtils.getSchemaFromContent()
            LOGGER.warn("Multiple MediaTypes found, using only the first one");
        }

        var mediaType = content.values().iterator().next();
        if (mediaType.getExample() != null) {
            if (isModel) {
                LOGGER.warn("Ignoring complex example on request body");
            } else {
                codegenParameter.example = mediaType.getExample().toString();
                return;
            }
        }

        if (mediaType.getExamples() != null && !mediaType.getExamples().isEmpty()) {
            Example example = mediaType.getExamples().values().iterator().next();
            if (example.getValue() != null) {
                if (isModel) {
                    LOGGER.warn("Ignoring complex example on request body");
                } else {
                    codegenParameter.example = example.getValue().toString();
                    return;
                }
            }
        }

        setParameterExampleValue(codegenParameter);
    }

    @Override
    public void setParameterExampleValue(CodegenParameter p) {
        p.example = ParameterExamples.of(p, this);
    }

    @Override
    public String toExampleValue(Schema p) {
        if (p.getExample() != null) {
            return escapeText(p.getExample().toString());
        } else {
            return null;
        }
    }

    @Override
    public String getSchemaType(Schema schema) {
        String typeFormat = ModelUtils.getType(schema) + "+" + schema.getFormat();
        if (typeMapping.containsKey(typeFormat)) {
            return typeMapping.get(typeFormat);
        }

        String openAPIType = super.getSchemaType(schema);

        // don't apply renaming on types from the typeMapping
        if (typeMapping.containsKey(openAPIType)) {
            return typeMapping.get(openAPIType);
        }

        if (null == openAPIType) {
            LOGGER.error("No Type defined for Schema {}", schema);
        }
        return toModelName(openAPIType);
    }

    @Override
    public String toOperationId(String operationId) {
        return operationNames.methodName(operationId);
    }

    @Override
    public CodegenModel fromModel(String name, Schema model) {
        var allDefinitions = ModelUtils.getSchemas(this.openAPI);
        CodegenModel codegenModel = super.fromModel(name, model);
        if (allDefinitions != null && codegenModel.parentSchema != null && codegenModel.hasEnums) {
            final var parentModel = allDefinitions.get(codegenModel.parentSchema);
            final CodegenModel parentCodegenModel = super.fromModel(codegenModel.parent, parentModel);
            codegenModel = ModelProperties.reconcileInlineEnums(codegenModel, parentCodegenModel);
        }
        if (model.getOneOf() != null || model.getAnyOf() != null && model.getDiscriminator() != null) {
            // I don't care what DefaultCodegen devs think about it
            if (model.getProperties() == null || model.getProperties().isEmpty()) {
                codegenModel.vars.clear();
                codegenModel.allVars.clear();
                codegenModel.requiredVars.clear();
                codegenModel.optionalVars.clear();
            } else {
                codegenModel.vars.removeIf(p -> !model.getProperties().containsKey(p.name));
                codegenModel.allVars.removeIf(p -> !model.getProperties().containsKey(p.name));
                codegenModel.requiredVars.removeIf(p -> !model.getProperties().containsKey(p.name));
                codegenModel.optionalVars.removeIf(p -> !model.getProperties().containsKey(p.name));
            }
        }
        ModelProperties.deduplicateNames(codegenModel, this);
        return codegenModel;
    }

    /**
     * The normalizer class is loaded by its name by the context class loader or the one of the generator. It is set only
     * when one of them sees it: a class that fails to load turns the whole normalization off.
     * <p>
     * TODO a workaround for a bug of OpenAPI Generator, see {@link KoraOpenAPINormalizer}: remove it when the generator fixes the bug.
     */
    private void useKoraNormalizer() {
        var className = KoraOpenAPINormalizer.class.getName();
        for (var classLoader : new ClassLoader[]{Thread.currentThread().getContextClassLoader(), OpenAPINormalizer.class.getClassLoader()}) {
            try {
                if (classLoader != null && Class.forName(className, false, classLoader) == KoraOpenAPINormalizer.class) {
                    this.openapiNormalizer.putIfAbsent("NORMALIZER_CLASS", className);
                    return;
                }
            } catch (ClassNotFoundException | LinkageError e) {
                // try the next one
            }
        }
        LOGGER.warn("Kora OpenAPI normalizer is not visible to the generator class loader, so `required` of an allOf member without a type is ignored");
    }

    // only access point Before models will be generated
    @Override
    public void processOpenAPI(OpenAPI openAPI) {
        super.processOpenAPI(openAPI);
        if (params.filterWithModels && openapiNormalizer.containsKey("FILTER")) {
            new UnusedSchemaFilter(openAPI).markUnusedSchemas();
        }
    }

    @Override
    public ModelsMap postProcessModels(ModelsMap objs) {
        // recursively add import for mapping one type to multiple imports
        List<Map<String, String>> recursiveImports = (List<Map<String, String>>) objs.get("imports");
        if (recursiveImports == null)
            return objs;

        ListIterator<Map<String, String>> listIterator = recursiveImports.listIterator();
        while (listIterator.hasNext()) {
            String _import = listIterator.next().get("import");
            // if the import package happens to be found in the importMapping (key)
            // add the corresponding import package to the list
            if (importMapping.containsKey(_import)) {
                Map<String, String> newImportMap = new HashMap<>();
                newImportMap.put("import", importMapping.get(_import));
                listIterator.add(newImportMap);
            }
        }

        return postProcessModelsEnum(objs);
    }

    protected void handleImplicitHeaders(CodegenOperation operation) {
        if (operation.allParams.isEmpty()) {
            return;
        }
        var copy = new ArrayList<>(operation.allParams);
        operation.allParams.clear();

        for (var p : copy) {
            if (p.isHeaderParam && (params.implicitHeaders || shouldBeImplicitHeader(p))) {
                operation.implicitHeadersParams.add(p);
                operation.headerParams.removeIf(header -> header.baseName.equals(p.baseName));
                LOGGER.info("Update operation [{}]. Remove header [{}] because it's marked to be implicit", operation.operationId, p.baseName);
            } else {
                operation.allParams.add(p);
            }
        }
    }

    protected boolean shouldBeImplicitHeader(CodegenParameter parameter) {
        return params.implicitHeadersRegex != null && params.implicitHeadersRegex.matcher(parameter.baseName).matches();
    }

    @Override
    public OperationsMap postProcessOperationsWithModels(OperationsMap objs, List<ModelMap> allModels) {
        var operations = objs.getOperations();
        var operationList = operations.getOperation();
        for (var op : operationList) {
            handleImplicitHeaders(op);
        }
        // called per tag right before its api templates are rendered, so request mappers file is skipped when there is nothing to put in it
        var isClient = params.codegenMode.isClient();
        var hasRequestMappers = operationList.stream()
            .anyMatch(op -> op.getHasFormParams() || isClient && MediaTypes.customBodyContentType(op.bodyParam) != null);
        generatedFiles.useRequestMappers(hasRequestMappers);
        for (var op : operationList) {
            for (var p : op.formParams) {
                var tag = FormParts.formPartTag(p);
                if (tag == null) {
                    continue;
                }
                if (formPartConverters.isEmpty()) {
                    generatedFiles.addFormPartsModule();
                }
                formPartConverters.add(op, p, tag);
            }
        }
        this.operationsByClassName.put(objs.getOperations().getClassname(), objs);
        return objs;
    }

    public String upperCase(String name) {
        return (name.length() > 0) ? (Character.toUpperCase(name.charAt(0)) + name.substring(1)) : "";
    }

    @Override
    public Map<String, Object> postProcessSupportingFileData(Map<String, Object> objs) {
        objs.put("vendorExtensions", this.vendorExtensions);
        return objs;
    }

    @Override
    public void preprocessOpenAPI(OpenAPI openAPI) {
        super.preprocessOpenAPI(openAPI);
        if (openAPI == null) {
            return;
        }
        // webhooks are not generated: the API templates only render `paths` operations
        openAPI.setWebhooks(null);
        operationNames.reserveClientNames(openAPI);
        security.fromOpenapi(openAPI, params.useSecurityDeclarationOrder, name -> upperCase(toVarName(name)));
        generatedFiles.addSupportingFiles(openAPI.getComponents().getSecuritySchemes());
    }

    @Override
    public String sanitizeName(String name, String removeCharRegEx, ArrayList<String> exceptionList) {
        // transliterate first, otherwise every cyrillic character is removed as a non-word one
        return super.sanitizeName(CyrillicNames.toLatin(name), removeCharRegEx, exceptionList);
    }

    @Override
    public String toEnumName(CodegenProperty property) {
        String name = CyrillicNames.toLatin(property.name);
        return sanitizeName(camelize(name)) + "Enum";
    }

    @Override
    public String toEnumVarName(String value, String datatype) {
        return enumVarNames.name(value, datatype);
    }

    @Override
    protected List<EnumVarMap> buildEnumVars(List<Object> values, String dataType) {
        List<EnumVarMap> enumVars = super.buildEnumVars(values, dataType);

        int truncateIdx = isRemoveEnumValuePrefix()
            ? findCommonPrefixOfVars(values).length()
            : 0;

        var rawNames = new ArrayList<String>();
        for (Object value : values) {
            String rawName = truncateIdx == 0
                ? String.valueOf(value)
                : value.toString().substring(truncateIdx);
            rawNames.add(rawName.isEmpty() ? value.toString() : rawName);
        }
        enumVarNames.assign(enumVars, rawNames, dataType);
        return enumVars;
    }

    @Override
    public ModelsMap postProcessModelsEnum(ModelsMap objs) {
        ModelsMap modelsMap = super.postProcessModelsEnum(objs);

        for (ModelMap mo : objs.getModels()) {
            CodegenModel cm = mo.getModel();

            if (cm.isEnum && cm.allowableValues != null) {
                EnumVarNames.addDeprecatedNames(cm.allowableValues);
            }
        }

        return modelsMap;
    }

    @Override
    public void updateCodegenPropertyEnum(CodegenProperty var) {
        super.updateCodegenPropertyEnum(var);

        Map<String, Object> allowableValues = var.allowableValues;
        if (var.mostInnerItems != null) {
            allowableValues = var.mostInnerItems.allowableValues;
        }

        if (allowableValues != null) {
            EnumVarNames.addDeprecatedNames(allowableValues);
        }
    }

    @Override
    public String toEnumValue(String value, String datatype) {
        if ("Integer".equals(datatype) || "Int".equals(datatype)) {
            return value;
        } else if ("Double".equals(datatype)) {
            // integral value must still be a double literal, e.g. 2 => 2.0 (valid in Java and Kotlin)
            return value.contains(".") || value.contains("e") || value.contains("E") ? value : value + ".0";
        } else if ("Long".equals(datatype)) {
            // add l to number, e.g. 2048 => 2048l
            return value + "l";
        } else if ("Float".equals(datatype)) {
            // add f to number, e.g. 3.14 => 3.14f
            return value + "f";
        } else if ("BigDecimal".equals(datatype)) {
            // use BigDecimal String constructor
            return "new BigDecimal(\"" + value + "\")";
        } else {
            return "\"" + escapeText(value) + "\"";
        }
    }

    @Override
    public CodegenResponse fromResponse(String responseCode, ApiResponse response) {
        var r = super.fromResponse(responseCode, response);
        for (var header : r.headers) {
            // toVarName keeps an all-uppercase name as is, a header name is case-insensitive: X-API-VERSION => xApiVersion
            if (header.name.matches("^[A-Z0-9_]*$")) {
                header.name = toVarName(header.name.toLowerCase(Locale.ROOT));
                header.nameInCamelCase = header.name;
                header.nameInPascalCase = camelize(header.name);
                header.getter = toGetter(header.name);
                header.setter = toSetter(header.name);
            }
        }
        return r;
    }

    @Override
    public CodegenOperation fromOperation(String path, String httpMethod, Operation operation, List<Server> servers) {
        CodegenOperation op = super.fromOperation(path, httpMethod, operation, servers);
        if (params.codegenMode.isClient() && params.rawBodyMode == CodegenParams.RawBodyMode.BODY
            && op.responses.stream().anyMatch(AbstractGenerator::isRawResponse)) {
            var successes = op.responses.stream().filter(AbstractGenerator::isSuccessCode).toList();
            if (!successes.isEmpty() && successes.stream().allMatch(AbstractGenerator::isRawResponse)) {
                for (var response : successes) {
                    response.vendorExtensions.put(AbstractGenerator.STREAMING_BODY, true);
                }
            } else {
                LOGGER.warn("Operation '{}' uses BYTES for raw response bodies because BODY requires all declared 2xx responses to have a raw body", op.operationId);
            }
        }
        op.path = sanitizePath(op.path);
        for (var p : op.allParams) {
            if (p.isDeepObject) {
                throw new IllegalArgumentException("""
                    Unsupported OpenAPI parameter `%s` in operation `%s`: object query parameters (`style: deepObject`) are not supported.

                    Kora `@Query` binds a parameter to a single value or a list of values and cannot expand an object into `%s[field]=value` pairs.

                    Fix: describe the parameter as a string or an array schema, or declare each object field as a separate query parameter.
                    """.formatted(p.baseName, op.operationId, p.baseName));
            }
        }
        var requestBody = ModelUtils.getReferencedRequestBody(this.openAPI, operation.getRequestBody());
        if (requestBody != null && requestBody.getContent() != null) {
            FormFieldEncodings.apply(op, requestBody.getContent());
        }
        security.registerOperation(op.operationId, operation);
        return op;
    }

    private static String sanitizePackageName(String packageName) {
        packageName = packageName.trim(); // FIXME: a parameter should not be assigned. Also declare the methods parameters as 'final'.
        packageName = packageName.replaceAll("[^a-zA-Z0-9_\\.]", "_");
        if (Strings.isNullOrEmpty(packageName)) {
            return "invalidPackageName";
        }
        return packageName;
    }

    private String sanitizePath(String p) {
        //prefer replace a ", instead of a fuLL URL encode for readability
        return p.replaceAll("\"", "%22");
    }

    @Override
    public String escapeQuotationMark(String input) {
        // remove " to avoid code injection
        return input.replace("\"", "");
    }

    @Override
    public String escapeUnsafeCharacters(String input) {
        return input.replace("*/", "*_/").replace("/*", "/_*");
    }

    @Override
    public String toRegularExpression(String pattern) {
        // JavaPoet and KotlinPoet escape string literals themselves
        return pattern;
    }

    /**
     * Output the Getter name for boolean property, e.g. isActive
     *
     * @param name the name of the property
     * @return getter name based on naming convention
     */
    @Override
    public String toBooleanGetter(String name) {
        return getterAndSetterCapitalize(name);
    }

    private <T> Map<String, T> sanitizeTagKeys(Map<String, T> byTag) {
        var result = new HashMap<String, T>();
        byTag.forEach((tag, value) -> result.put("*".equals(tag) ? tag : sanitizeTag(tag), value));
        return result;
    }

    @Override
    public String sanitizeTag(String tag) {
        // PascalCase where a run of capitals is one word, so an api class and its config path read as words:
        // PETS -> Pets, APIKeys -> ApiKeys, pet_store -> PetStore. Tags `pets`, `Pets` and `PETS` are one api
        var name = new StringBuilder();
        for (var word : sanitizeName(tag).split("_+|(?<=[a-z0-9])(?=[A-Z])|(?<=[A-Z])(?=[A-Z][a-z])")) {
            if (!word.isEmpty()) {
                name.append(Character.toUpperCase(word.charAt(0))).append(word.substring(1).toLowerCase(Locale.ROOT));
            }
        }
        tag = name.toString();

        // tag starts with numbers
        if (tag.matches("^\\d.*")) {
            tag = "Class" + tag;
        }
        return tag;
    }

    /**
     * Camelize the method name of the getter and setter
     *
     * @param name string to be camelized
     * @return Camelized string
     */
    @Override
    public String getterAndSetterCapitalize(String name) {
        CamelizeOption lowercaseFirstLetter = CamelizeOption.UPPERCASE_FIRST_CHAR;
        if (name == null || name.length() == 0) {
            return name;
        }
        name = toVarName(name);
        //
        // Let the property name capitalized
        // except when the first letter of the property name is lowercase and the second letter is uppercase
        // Refer to section 8.8: Capitalization of inferred names of the JavaBeans API specification
        // http://download.oracle.com/otn-pub/jcp/7224-javabeans-1.01-fr-spec-oth-JSpec/beans.101.pdf)
        //
        if (name.length() > 1 && Character.isLowerCase(name.charAt(0)) && Character.isUpperCase(name.charAt(1))) {
            lowercaseFirstLetter = CamelizeOption.LOWERCASE_FIRST_CHAR;
        }
        return camelize(name, lowercaseFirstLetter);
    }

    @Override
    public void postProcessFile(File file, String fileType) {
        JavaPostProcessCommand.run(file);
    }

    @Override
    protected void addAdditionPropertiesToCodeGenModel(CodegenModel codegenModel, Schema schema) {
        if (!supportsAdditionalPropertiesWithComposedSchema) {
            // The additional (undeclared) propertiees are modeled in Java as a HashMap.
            //
            // 1. supportsAdditionalPropertiesWithComposedSchema is set to false:
            //    The generated model class extends from the HashMap. That does not work
            //    with composed schemas that also use a discriminator because the model class
            //    is supposed to extend from the generated parent model class.
            // 2. supportsAdditionalPropertiesWithComposedSchema is set to true:
            //    The HashMap is a field.
            super.addAdditionPropertiesToCodeGenModel(codegenModel, schema);
        }

        // See https://github.com/OpenAPITools/openapi-generator/pull/1729#issuecomment-449937728
        var s = ModelUtils.getAdditionalProperties(schema);
        // 's' may be null if 'additionalProperties: false' in the OpenAPI schema.
        if (s != null) {
            codegenModel.additionalPropertiesType = getSchemaType(s);
            addImport(codegenModel, codegenModel.additionalPropertiesType);
        }
    }


    @Override
    protected ImmutableMap.Builder<String, Mustache.Lambda> addMustacheLambdas() {
        return super.addMustacheLambdas()
            .put("classname", (fragment, out) -> {
                var text = fragment.execute();
                out.write(this.upperCase(toVarName(text)));
            })
            .put("javaApiResponses", javaGen(new ApiResponseGenerator()))
            .put("javaModel", javaGen(new ModelGenerator()))
            .put("javaClientApi", javaGen(new ClientApiGenerator()))
            .put("javaClientRequestMappers", javaGen(new ClientRequestMapperGenerator()))
            .put("javaClientApiResponseMapper", javaGen(new ClientResponseMapperGenerator()))
            .put("javaClientSecuritySchema", javaGen(new ClientSecuritySchemaGenerator()))
            .put("javaFormPartsModule", javaGen(new FormPartsModuleGenerator()))
            .put("javaServerApi", javaGen(new ServerApiGenerator()))
            .put("javaServerApiDelegate", javaGen(new ServerApiDelegateGenerator()))
            .put("javaServerApiModule", javaGen(new ServerApiModuleGenerator()))
            .put("javaServerRequestMappers", javaGen(new ServerRequestMapperGenerator()))
            .put("javaServerResponseMappers", javaGen(new ServerResponseMapperGenerator()))
            .put("javaServerSecuritySchema", javaGen(new ServerSecuritySchemaGenerator()))
            .put("kotlinApiResponses", kotlinGen(new io.koraframework.openapi.generator.kotlingen.ApiResponseGenerator()))
            .put("kotlinClientApi", kotlinGen(new io.koraframework.openapi.generator.kotlingen.ClientApiGenerator()))
            .put("kotlinClientRequestMappers", kotlinGen(new io.koraframework.openapi.generator.kotlingen.ClientRequestMapperGenerator()))
            .put("kotlinClientResponseMappers", kotlinGen(new io.koraframework.openapi.generator.kotlingen.ClientResponseMapperGenerator()))
            .put("kotlinClientSecuritySchema", kotlinGen(new io.koraframework.openapi.generator.kotlingen.ClientSecuritySchemaGenerator()))
            .put("kotlinFormPartsModule", kotlinGen(new io.koraframework.openapi.generator.kotlingen.FormPartsModuleGenerator()))
            .put("kotlinModel", kotlinGen(new io.koraframework.openapi.generator.kotlingen.ModelGenerator()))
            .put("kotlinServerApi", kotlinGen(new io.koraframework.openapi.generator.kotlingen.ServerApiGenerator()))
            .put("kotlinServerApiDelegate", kotlinGen(new io.koraframework.openapi.generator.kotlingen.ServerApiDelegateGenerator()))
            .put("kotlinServerApiModule", kotlinGen(new io.koraframework.openapi.generator.kotlingen.ServerApiModuleGenerator()))
            .put("kotlinServerRequestMappers", kotlinGen(new io.koraframework.openapi.generator.kotlingen.ServerRequestMappersGenerator()))
            .put("kotlinServerResponseMappers", kotlinGen(new io.koraframework.openapi.generator.kotlingen.ServerResponseMappersGenerator()))
            .put("kotlinServerSecuritySchema", kotlinGen(new io.koraframework.openapi.generator.kotlingen.ServerSecuritySchemaGenerator()))
            ;
    }

    private void configure(AbstractGenerator<?, ?> gen) {
        gen.apiPackage = apiPackage;
        gen.modelPackage = modelPackage;
        gen.outputFolder = outputFolder;
        gen.params = params;
        gen.models = models;
        gen.operationsByClassName = operationsByClassName;
        gen.security = security;
        gen.typeMapping = typeMapping;
        gen.naming = new KoraCodegen();
        gen.hierarchy = new ModelHierarchy(models, modelPackage, gen.naming);
        gen.unions = new Unions(models, modelPackage);
    }

    <C, T extends AbstractGenerator<C, JavaFile>> Mustache.Lambda javaGen(T gen) {
        return (frag, out) -> {
            configure(gen);
            gen.generate((C) frag.context()).writeTo(out);
        };
    }

    <C, T extends AbstractGenerator<C, FileSpec>> Mustache.Lambda kotlinGen(T gen) {
        return (frag, out) -> {
            configure(gen);
            gen.generate((C) frag.context()).writeTo(out);
        };
    }

    @Override
    public void postProcess() {
        formPartConverters.log(params.codegenMode.isClient());
        if (!params.codegenMode.isClient() || operationsByClassName.isEmpty()) {
            return;
        }

        var clients = operationsByClassName.keySet().stream()
            .sorted()
            .map(clientName -> "  - " + clientName + " -> " + params.clientConfigPath(clientName) + " (configPath)")
            .collect(Collectors.joining("\n"));
        LOGGER.info("Generated Kora OpenAPI HTTP clients and config paths:\n{}", clients);
    }
}
