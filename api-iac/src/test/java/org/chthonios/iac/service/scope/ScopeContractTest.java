package org.chthonios.iac.service.scope;

import java.util.List;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

class ScopeContractTest {
    static List<String> engines() { return ScopeDatabase.engines(); }

    private void check(String engine, String scenario) throws Exception {
        try (var contract = new ScopeContract(engine)) {
            contract.run(scenario);
        }
    }

    @ParameterizedTest @MethodSource("engines")
    void ledgerRace(String engine) throws Exception { check(engine, "ledgerRace"); }

    @ParameterizedTest @MethodSource("engines")
    void privacy(String engine) throws Exception { check(engine, "privacy"); }

    @ParameterizedTest @MethodSource("engines")
    void reference(String engine) throws Exception { check(engine, "reference"); }

    @ParameterizedTest @MethodSource("engines")
    void recovery(String engine) throws Exception { check(engine, "recovery"); }

    @ParameterizedTest @MethodSource("engines")
    void permissions(String engine) throws Exception { check(engine, "permissions"); }

    @ParameterizedTest @MethodSource("engines")
    void retry(String engine) throws Exception { check(engine, "retry"); }
}
