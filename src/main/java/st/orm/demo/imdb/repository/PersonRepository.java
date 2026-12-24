package st.orm.demo.imdb.repository;

import static st.orm.Operator.EQUALS_IGNORE_CASE;
import static st.orm.Operator.STARTS_WITH_IGNORE_CASE;
import static st.orm.demo.imdb.repository.SearchText.folded;
import static st.orm.demo.imdb.repository.SearchText.searchText;

import java.util.List;
import st.orm.Scrollable;
import st.orm.Window;
import st.orm.demo.imdb.model.Person;
import st.orm.demo.imdb.model.Person_;
import st.orm.repository.EntityRepository;

/**
 * Person lookups for the detail page use the inherited CRUD methods
 * (getById, findAllByRef); search and suggestions are the queries below.
 */
public interface PersonRepository extends EntityRepository<Person, String> {

    /**
     * Name search with keyset scrolling. Every word of the query must occur
     * in the name, ignoring case and accents, so "reeves keanu" finds Keanu
     * Reeves and "penelope cruz" finds Penélope Cruz; a query of words under
     * three letters matches the start of the name. The database removes the
     * accents from the names and the query alike ({@link SearchText#folded}),
     * through the expression its trigram index is built on. A name equal to
     * the query comes first and a name starting with it next; scroll follows
     * the ranks.
     */
    default Window<Person> searchByName(String query, Scrollable<Person> scrollable) {
        String name = searchText(query);
        return select()
                .where(it -> it.search(name, folded(Person_.primaryName)))
                .orderFirst(it -> it.where(folded(Person_.primaryName), EQUALS_IGNORE_CASE, name))
                .orderFirst(it -> it.where(folded(Person_.primaryName), STARTS_WITH_IGNORE_CASE, name))
                .scroll(scrollable);
    }

    /**
     * Name suggestions for the search auto-complete. Like the movie
     * suggestions it uses suggest, so every keystroke reads the trigram
     * index of V1 and every word matches at the start of a word of the name:
     * "ree" suggests Keanu Reeves but not Morgan Freeman, whom the search
     * page finds. A query of words under three letters matches the start of
     * the name, so "ke" suggests Keanu Reeves; once a word reaches three
     * letters, a shorter one is tested only on the names it found, so in
     * "de niro" "niro" finds the names and "de" narrows them. One letter
     * suggests nothing. No words are ignored: the particles of names, such as
     * "de" and "van", are what the user types to find De Niro or Van Damme.
     * They are ranked as {@link #searchByName} ranks them, alphabetically
     * within each rank.
     */
    default List<Person> findNameSuggestions(String query, int limit) {
        String name = searchText(query);
        return select()
                .where(it -> it.suggest(name, folded(Person_.primaryName)))
                .orderFirst(it -> it.where(folded(Person_.primaryName), EQUALS_IGNORE_CASE, name))
                .orderFirst(it -> it.where(folded(Person_.primaryName), STARTS_WITH_IGNORE_CASE, name))
                .orderBy(Person_.primaryName)
                .limit(limit)
                .getResultList();
    }
}
