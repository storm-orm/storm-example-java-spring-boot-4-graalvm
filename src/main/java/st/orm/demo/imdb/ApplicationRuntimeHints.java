package st.orm.demo.imdb;

import java.util.ArrayList;
import java.util.List;
import org.springframework.aot.hint.MemberCategory;
import org.springframework.aot.hint.RuntimeHints;
import org.springframework.aot.hint.RuntimeHintsRegistrar;
import org.springframework.aot.hint.TypeReference;
import org.springframework.beans.factory.config.BeanDefinition;
import org.springframework.context.annotation.ClassPathScanningCandidateComponentProvider;
import st.orm.demo.imdb.repository.ProlificActor;

/**
 * The application's own reachability metadata. Storm ships its native-image metadata with storm-core and
 * registers entities and repositories through the Spring AOT hints in storm-spring, so everything below is an
 * application concern, not a Storm one:
 *
 * <ul>
 *   <li><b>Templates</b>: Thymeleaf evaluates expressions through SpEL, which invokes methods reflectively on
 *       whatever the expressions touch: the #numbers/#strings/#uris utility objects and plain JDK value and
 *       collection types (even String.isEmpty()).</li>
 *   <li><b>Jackson 3</b>: Spring resolves the JsonMapper reflectively when it builds the HTTP message
 *       converters.</li>
 *   <li><b>View models</b>: view and API models are read reflectively by Thymeleaf/SpEL and the serialization
 *       infrastructure. The result types a query selects into are marked @GenerateMetamodel, and Storm registers
 *       those itself.</li>
 * </ul>
 */
class ApplicationRuntimeHints implements RuntimeHintsRegistrar {

    @Override
    public void registerHints(RuntimeHints hints, ClassLoader classLoader) {
        // Jackson 3, resolved reflectively by the message converter setup.
        for (String name : List.of("tools.jackson.databind.json.JsonMapper",
                "tools.jackson.databind.json.JsonMapper$Builder")) {
            hints.reflection().registerType(TypeReference.of(name),
                    MemberCategory.INVOKE_DECLARED_CONSTRUCTORS,
                    MemberCategory.INVOKE_PUBLIC_METHODS);
        }

        // Types the Thymeleaf templates touch through SpEL expressions.
        for (String name : List.of(
                "org.thymeleaf.expression.Numbers",
                "org.thymeleaf.expression.Strings",
                "org.thymeleaf.expression.Uris",
                "java.lang.String", "java.lang.Integer", "java.lang.Long",
                "java.lang.Boolean", "java.lang.Double", "java.math.BigDecimal",
                "java.time.Instant",
                "java.util.ArrayList",
                "java.util.LinkedHashMap",
                "java.util.Collections$SingletonList",
                "java.util.Collections$UnmodifiableList",
                "java.util.Collections$UnmodifiableRandomAccessList",
                "java.util.ImmutableCollections$List12",
                "java.util.ImmutableCollections$ListN",
                "java.util.ImmutableCollections$SubList")) {
            hints.reflection().registerType(TypeReference.of(name), MemberCategory.INVOKE_PUBLIC_METHODS);
        }

        // View models and API models from the application packages. The repository package is not among them:
        // Storm registers the result types it selects into, which leaves ProlificActor, a shape the repository
        // assembles itself.
        var scanner = new ClassPathScanningCandidateComponentProvider(false);
        scanner.addIncludeFilter((metadataReader, metadataReaderFactory) -> true);
        List<String> models = scan(scanner, List.of("model", "service", "serialization", "web"));
        models.add(ProlificActor.class.getName());
        for (String name : models) {
            hints.reflection().registerType(TypeReference.of(name),
                    MemberCategory.INVOKE_DECLARED_CONSTRUCTORS,
                    MemberCategory.INVOKE_PUBLIC_METHODS);
        }

        // Jackson resolves the element type of a List<T> component through the array class T[], which a native image
        // holds only when it is registered: the arrays of the view models and of the result types the views carry.
        for (String name : scan(scanner, List.of("model", "repository", "service", "serialization", "web"))) {
            hints.reflection().registerType(TypeReference.of(name + "[]"));
        }
    }

    private static List<String> scan(ClassPathScanningCandidateComponentProvider scanner, List<String> subpackages) {
        List<String> names = new ArrayList<>();
        for (String subpackage : subpackages) {
            for (BeanDefinition candidate : scanner.findCandidateComponents("st.orm.demo.imdb." + subpackage)) {
                names.add(candidate.getBeanClassName());
            }
        }
        return names;
    }
}
