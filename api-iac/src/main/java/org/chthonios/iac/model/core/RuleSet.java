package org.chthonios.iac.model.core;

import org.chthonios.core.lang.BadRequestException;
import org.apache.commons.lang3.StringUtils;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * IAC resource representing a Drools rule set. Extends {@link Resource} and provides static
 * factory methods to marshal a rule-set spec (expressed as a YAML-derived map or raw DRL string)
 * into valid Drools Rule Language (DRL) source and to extract global variable declarations.
 *
 * @since 1.0.0
 */
public class RuleSet extends Resource {

    /**
     * Default no-arg constructor for deserialisation.
     */
    public RuleSet() {
    }

    /**
     * Constructs a {@code RuleSet} with the given metadata and spec payload.
     *
     * @param metadata the resource metadata
     * @param spec     the rule-set spec object (either a {@code String} of DRL or a structured {@code Map})
     */
    public RuleSet(ResourceMetadata metadata, Object spec) {
        super("iac.chthonios.org/v1", "RuleSet", metadata);
        this.spec = spec;
    }

    /**
     * Marshals the spec of the given {@link RuleSet} into a DRL source string.
     *
     * @param ruleSet the rule set whose spec is to be marshalled
     * @return the DRL source string
     * @throws Exception if the spec is null or contains invalid constructs
     */
    public static String marshallToDrl(RuleSet ruleSet) throws Exception {
        return marshallToDrl(ruleSet.getSpec());
    }

    /**
     * Marshals a raw spec object into a DRL source string. The spec may be a raw DRL
     * {@code String} or a structured {@code Map} with keys {@code package}, {@code imports},
     * {@code declares}, {@code rules}, and {@code functions}.
     *
     * @param spec the spec object to marshal
     * @return the DRL source string
     * @throws Exception if {@code spec} is null or structurally invalid
     */
    public static String marshallToDrl(Object spec) throws Exception {
        var sb = new StringBuilder();
        switch (spec) {
            case null -> throw new BadRequestException("RuleSet spec cannot be null.");
            case String s -> {
                return spec.toString();
            }
            case Map<?, ?> map -> {
                var pkg = map.get("package");
                sb.append(marshallPackage(pkg));

                var imports = map.get("imports");
                sb.append(marshallImports(imports));

                var declares = map.get("declares");
                sb.append(marshallDeclares(declares));

                var rules = map.get("rules");
                sb.append(marshallRules(rules));

                var functions = map.get("functions");
                sb.append(marshallFunctions(functions));
            }
            default -> {
            }
        }

        return sb.toString();
    }

    /**
     * Marshals the package declaration from the spec map entry.
     *
     * @param pkg the package value (must be a {@code String})
     * @return the DRL package declaration, or an empty string if {@code null}
     * @throws Exception if {@code pkg} is not a {@code String}
     */
    private static String marshallPackage(Object pkg) throws Exception {
        var sb = new StringBuilder();
        if (pkg == null) return "";
        if (pkg instanceof String spkg) {
            if (spkg.startsWith("package ")) spkg = spkg.substring("package ".length());
            sb.append(String.format("package %s;\n", spkg));
        } else {
            throw new BadRequestException("RuleSet package must be type String");
        }

        return sb.toString();
    }

    /**
     * Marshals the imports clause from the spec map entry.
     *
     * @param imports the imports value (a {@code String} or {@code List} of {@code String})
     * @return the DRL import declarations, or an empty string if {@code null}
     * @throws Exception if {@code imports} is not a {@code String} or {@code List<String>}
     */
    private static String marshallImports(Object imports) throws Exception {
        var sb = new StringBuilder();
        switch (imports) {
            case null -> {
                return "";
            }
            case String simports -> {
                if (simports.startsWith("import ")) simports = simports.substring("import ".length());
                sb.append(String.format("import %s;\n", simports));
            }
            case List<?> limports -> {
                for (Object imprt : limports) {
                    if (!(imprt instanceof String))
                        throw new BadRequestException("RuleSet imports list items must be type String");
                    var simprt = imprt.toString();
                    if (simprt.startsWith("import ")) simprt = simprt.substring("import ".length());
                    sb.append(String.format("import %s;\n", simprt));
                }
            }
            default -> throw new BadRequestException("RuleSet imports clause must be type String or List of String");
        }

        return sb.toString();
    }

    /**
     * Marshals the declares clause from the spec map entry.
     *
     * @param declares the declares value (a {@code String} or {@code List} of {@code String})
     * @return the DRL declare blocks, or an empty string if {@code null}
     * @throws Exception if {@code declares} is not a {@code String} or {@code List<String>}
     */
    private static String marshallDeclares(Object declares) throws Exception {
        var sb = new StringBuilder();
        switch (declares) {
            case null -> {
                return "";
            }
            case String sdeclaress -> {
                if (sdeclaress.startsWith("declare ")) sdeclaress = sdeclaress.substring("declare ".length());
                sb.append(String.format("declare %s", sdeclaress));
            }
            case List<?> ldeclares -> {
                for (Object declare : ldeclares) {
                    if (!(declare instanceof String))
                        throw new BadRequestException("RuleSet declares list items must be type String");
                    var simprt = declare.toString();
                    if (simprt.startsWith("declare ")) simprt = simprt.substring("declare ".length());
                    sb.append(String.format("declare %s", simprt));
                }
            }
            default -> throw new BadRequestException("RuleSet declares clause must be type String or List of String");
        }

        return sb.toString();
    }

    /**
     * Marshals the rules clause from the spec map entry.
     *
     * @param rules the rules value (a non-empty {@code String} or {@code List})
     * @return the DRL rule blocks
     * @throws Exception if {@code rules} is null, empty, or structurally invalid
     */
    private static String marshallRules(Object rules) throws Exception {
        var sb = new StringBuilder();
        switch (rules) {
            case null -> throw new BadRequestException("RuleSet rules clause cannot be null");
            case String s -> {
                if (StringUtils.isEmpty(s))
                    throw new BadRequestException("RuleSet rules clause cannot be empty");
                sb.append(String.format("%s\n", rules));
            }
            case List<?> lrules -> {
                for (Object rule : lrules) {
                    if (rule instanceof String) {
                        sb.append(String.format("%s\n", rule));
                    } else if (rule instanceof Map<?, ?> mrule) {
                        sb.append(marshallRule(mrule));
                    } else {
                        throw new BadRequestException("RuleSet rules list items must be type String or (name:, when:, then:)");
                    }
                }
            }
            default -> throw new BadRequestException("RuleSet rules must be type String or List of String");
        }

        return sb.toString();
    }

    /**
     * Marshals a single rule map with {@code name}, {@code when}, {@code then}, and optional
     * {@code attributes} keys into a DRL rule block.
     *
     * @param rule the rule map
     * @return the DRL rule block string
     * @throws Exception if required keys are missing or have wrong types
     */
    private static String marshallRule(Map<?, ?> rule) throws Exception {
        var sb = new StringBuilder();
        var name = rule.get("name");
        var attributes = rule.get("attributes");
        var when = rule.get("when");
        var then = rule.get("then");

        if (name == null || when == null || then == null)
            throw new BadRequestException("Rule name, when and then clauses cannot be null.");

        if (name instanceof String) {
            sb.append(String.format("rule \"%s\"\n", name));
        } else {
            throw new BadRequestException("Rule name must be type String");
        }

        if (attributes instanceof String sattributes) {
            sb.append(String.format("%s\n", sattributes));
        } else if (attributes instanceof List<?> lattributes) {
            for (Object lattribute : lattributes) {
                if (lattribute instanceof String sitem) {
                    sb.append(String.format("%s\n;", sitem));
                } else throw new BadRequestException("Rule attributes clause must be type String or List of String");
            }
        }

        if (when instanceof String swhen) {
            if (swhen.startsWith("when")) swhen = swhen.substring("when".length());
            sb.append(String.format("when\n  %s", swhen));
        } else if (when instanceof List<?> lwhen) {
            sb.append("when\n");
            for (Object whenItem : lwhen) {
                if (whenItem instanceof String) {
                    sb.append(String.format("  %s\n", whenItem));
                } else if (whenItem instanceof Map<?, ?> mwhen) {
                    sb.append(marshallWhen(mwhen));
                }
            }
        }

        if (then instanceof String sthen) {
            if (sthen.startsWith("then")) sthen = sthen.substring("when".length());
            sb.append(String.format("then\n", sthen));
        } else if (then instanceof List<?> lthen) {
            sb.append("then\n");
            for (Object thenItem : lthen) {
                if (thenItem instanceof String) {
                    sb.append(String.format("  %s\n", thenItem));
                } else throw new BadRequestException("Rule then clause must be type String or List of String");
            }
        }
        sb.append("end\n");

        return sb.toString();
    }

    /**
     * Marshals a {@code when} condition map with {@code given}, {@code as}, and optional
     * {@code having} keys into a DRL pattern condition string.
     *
     * @param rule the when-condition map
     * @return the DRL condition string
     * @throws Exception if required keys are missing or have wrong types
     */
    private static String marshallWhen(Map<?, ?> rule) throws Exception {
        var sb = new StringBuilder();
        var given = rule.get("given");
        var as = rule.get("as");
        var having = rule.get("having");

        if (given == null) throw new BadRequestException("Rule when given clause cannot be null");

        if (as instanceof String sas) {
            sb.append(String.format("%s: ", as));
        } else throw new BadRequestException("Rule when as clause must be type String");

        if (given instanceof String sgiven) {
            sb.append(String.format("%s", sgiven));
        }

        if (having instanceof String shaving) {
            sb.append(String.format("[ %s ]\n", shaving));
        } else if (having instanceof List<?> lhaving) {
            List<String> vals = new ArrayList<>();
            for (Object val : lhaving) {
                if (val instanceof String sval) {
                    vals.add(sval);
                } else throw new BadRequestException("Rule having clause must be type String or List of String");
            }
            sb.append(String.format("( %s )\n", String.join(", ", vals)));
        }

        return sb.toString();
    }

    /**
     * Marshals the functions clause from the spec map entry.
     *
     * @param functions the functions value (a {@code String} or {@code List} of {@code String})
     * @return the DRL function declarations, or an empty string if {@code null}
     * @throws Exception if {@code functions} is not a {@code String} or {@code List<String>}
     */
    private static String marshallFunctions(Object functions) throws Exception {
        var sb = new StringBuilder();
        switch (functions) {
            case null -> {
                return "";
            }
            case String sfunctionss -> {
                if (sfunctionss.startsWith("function ")) sfunctionss = sfunctionss.substring("function ".length());
                sb.append(String.format("function %s\n", sfunctionss));
            }
            case List<?> lfunctions -> {
                for (Object function : lfunctions) {
                    if (!(function instanceof String))
                        throw new BadRequestException("RuleSet functions list items must be type String");
                    var simprt = function.toString();
                    if (simprt.startsWith("function ")) simprt = simprt.substring("function ".length());
                    sb.append(String.format("function %s\n", simprt));
                }
            }
            default -> throw new BadRequestException("RuleSet functions must be type String or List of String");
        }

        return sb.toString();
    }

    /**
     * Extracts the globals map from the given {@link RuleSet} spec.
     *
     * @param ruleSet the rule set whose globals are to be extracted
     * @return a map of global variable names to their values; empty if no globals are declared
     * @throws Exception if the globals clause is not a {@code Map<String, Object>} or keys are not strings
     */
    public static Map<String, Object> marshallGlobals(RuleSet ruleSet) throws Exception {
        return marshallGlobals(ruleSet.getSpec());
    }

    /**
     * Extracts the globals map from a raw spec object.
     *
     * @param spec the spec object (expected to be a {@code Map} containing a {@code globals} key)
     * @return a map of global variable names to their values; empty if no globals are declared
     * @throws Exception if the globals clause is present but not a {@code Map<String, Object>}
     *                   or if a global key is not a {@code String}
     */
    private static Map<String, Object> marshallGlobals(Object spec) throws Exception {
        var result = new HashMap<String, Object>();
        if (spec instanceof Map<?, ?> map) {
            var globals = map.get("globals");
            if (globals == null) return result;
            if (globals instanceof Map<?, ?> mglobals) {
                for (Object key : mglobals.keySet()) {
                    if (key instanceof String k) {
                        result.put(k, mglobals.get(k));
                    } else throw new BadRequestException("Rule global key must be type String");
                }
            } else {
                throw new BadRequestException("RuleSet global clause must be type Map ( String, Object )");
            }
        }

        return result;
    }
}
