package st.orm.demo.imdb.repository;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import org.junit.jupiter.api.Test;
import st.orm.Scrollable;
import st.orm.Window;
import st.orm.demo.imdb.TestSupport;
import st.orm.demo.imdb.model.Person;
import st.orm.demo.imdb.model.Person_;
import st.orm.template.ORMTemplate;
import st.orm.test.CapturedSql.Operation;
import st.orm.test.SqlCapture;
import st.orm.test.StormTest;

@StormTest(scripts = {"/schema.sql", "/data.sql"})
class PersonRepositoryTest {

    @Test
    void searchByNameReadsTheMatchingPeopleInOneStatement(ORMTemplate orm, SqlCapture capture) {
        PersonRepository personRepository = orm.repository(PersonRepository.class);
        Window<Person> window = capture.execute(() ->
                personRepository.searchByName("FREEMAN", Scrollable.of(Person_.id, 10)));
        TestSupport.printStatements(capture, "searchByName");
        assertEquals(1, capture.count(Operation.SELECT));
        assertEquals(List.of("Morgan Freeman"), window.content().stream().map(Person::primaryName).toList());
    }

    @Test
    void findNameSuggestionsRanksANameStartingWithTheQueryFirstThenByName(ORMTemplate orm, SqlCapture capture) {
        PersonRepository personRepository = orm.repository(PersonRepository.class);
        List<Person> suggestions = capture.execute(() ->
                personRepository.findNameSuggestions("rob", 10));
        TestSupport.printStatements(capture, "findNameSuggestions");
        assertEquals(1, capture.count(Operation.SELECT));
        assertEquals(List.of("Robert De Niro", "Robin Wright", "Tim Robbins"),
                suggestions.stream().map(Person::primaryName).toList());
    }

    @Test
    void findNameSuggestionsMatchesEveryWordAtTheStartOfAWord(ORMTemplate orm) {
        PersonRepository personRepository = orm.repository(PersonRepository.class);
        // "free" starts the second word of Morgan Freeman's name; "ree" starts no word of it.
        assertEquals(List.of("Morgan Freeman"), suggestedNames(personRepository, "free"));
        assertEquals(List.of("Keanu Reeves"), suggestedNames(personRepository, "ree"));
        // "niro" finds the name and "de", shorter than three letters, narrows it.
        assertEquals(List.of("Robert De Niro"), suggestedNames(personRepository, "de niro"));
        assertEquals(List.of(), suggestedNames(personRepository, "al niro"));
    }

    @Test
    void findNameSuggestionsMatchesAQueryOfShortWordsAsTheStartOfTheName(ORMTemplate orm) {
        PersonRepository personRepository = orm.repository(PersonRepository.class);
        assertEquals(List.of("Keanu Reeves"), suggestedNames(personRepository, "ke"));
        assertEquals(List.of("Al Pacino"), suggestedNames(personRepository, "al pa"));
        // "fr" starts the second word of Morgan Freeman's name, not the name.
        assertEquals(List.of(), suggestedNames(personRepository, "fr"));
        // One letter suggests nothing.
        assertEquals(List.of(), suggestedNames(personRepository, "k"));
    }

    private static List<String> suggestedNames(PersonRepository personRepository, String query) {
        return personRepository.findNameSuggestions(query, 10)
                .stream().map(Person::primaryName).toList();
    }

    @Test
    void searchByNameMatchesEveryWordOfTheQueryInAnyOrder(ORMTemplate orm) {
        PersonRepository personRepository = orm.repository(PersonRepository.class);
        assertEquals(List.of("Keanu Reeves"), names(personRepository, "reeves keanu"));
        assertEquals(List.of(), names(personRepository, "keanu freeman"));
    }

    private static List<String> names(PersonRepository personRepository, String query) {
        return personRepository.searchByName(query, Scrollable.of(Person_.id, 10))
                .content().stream().map(Person::primaryName).toList();
    }
}
