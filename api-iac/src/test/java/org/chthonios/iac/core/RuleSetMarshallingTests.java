package org.chthonios.iac.core;

import tools.jackson.databind.ObjectMapper;
import tools.jackson.dataformat.yaml.YAMLFactory;
import org.chthonios.iac.AbstractIacServiceTest;
import org.chthonios.iac.conf.ResourceLoader;
import org.chthonios.iac.model.core.RuleSet;
import org.junit.jupiter.api.Assertions;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.ActiveProfiles;

import static org.springframework.boot.test.context.SpringBootTest.WebEnvironment.MOCK;

@SpringBootTest(webEnvironment = MOCK)
@AutoConfigureMockMvc
@ActiveProfiles("unit-test")
public class RuleSetMarshallingTests extends AbstractIacServiceTest {

    public RuleSetMarshallingTests(@Autowired ObjectMapper objectMapper, @Autowired YAMLFactory yamlFactory,
                                   @Autowired ResourceLoader resourceLoader) {
        super(objectMapper, yamlFactory, resourceLoader);
    }

    @Test
    public void simpleStringPackage() throws Exception {
        var spec = """
                import org.chthonios.launch.model.VirtualMachine
                
                declare VirtualMachine
                    @role( event )
                end
                rule "the-first-ruleSet-of-rules-club"
                when
                   $vm : VirtualMachine()
                then
                    $vm.getMetadata().getAnnotations().put("hello","vm!");
                    System.out.println("We don't talk about rules club!");
                end
                """;

        var drl = RuleSet.marshallToDrl(spec);
        Assertions.assertEquals(spec, drl);
    }

    @Test
    public void simpleYamlPackage() throws Exception {
        var spec = fromYaml("""
                imports: 'org.chthonios.launch.model.VirtualMachine'
                declares: |
                  declare VirtualMachine
                    @role( event )
                  end
                rules:
                  - name: 'the-first-ruleSet-of-rules-club'
                    when:
                      - '$vm : VirtualMachine()'
                    then:
                      - $vm.getMetadata().getAnnotations().put("hello","vm!");
                      - System.out.println("We don't talk about rules club!");
                """);

        var drl = RuleSet.marshallToDrl(spec);
        Assertions.assertEquals("""
                import org.chthonios.launch.model.VirtualMachine;
                declare VirtualMachine
                  @role( event )
                end
                rule "the-first-ruleSet-of-rules-club"
                when
                  $vm : VirtualMachine()
                then
                  $vm.getMetadata().getAnnotations().put("hello","vm!");
                  System.out.println("We don't talk about rules club!");
                end
                """, drl);
    }

}
