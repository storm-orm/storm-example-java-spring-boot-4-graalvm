package st.orm.demo.imdb.repository;

import static st.orm.Match.anywhere;
import static st.orm.Match.wordStart;
import static st.orm.Operator.EQUALS;
import static st.orm.Operator.EQUALS_IGNORE_CASE;
import static st.orm.Operator.IS_NOT_NULL;
import static st.orm.Operator.LESS_THAN_OR_EQUAL;
import static st.orm.Operator.STARTS_WITH_IGNORE_CASE;
import static st.orm.demo.imdb.repository.SearchText.folded;
import static st.orm.demo.imdb.repository.SearchText.searchText;
import static st.orm.template.Templates.sql;

import java.util.List;
import java.util.Set;
import st.orm.Data;
import st.orm.Scrollable;
import st.orm.Window;
import st.orm.demo.imdb.model.Genre;
import st.orm.demo.imdb.model.Movie;
import st.orm.demo.imdb.model.MovieGenre;
import st.orm.demo.imdb.model.MovieGenre_;
import st.orm.demo.imdb.model.Movie_;
import st.orm.demo.imdb.model.Principal;
import st.orm.demo.imdb.model.Principal_;
import st.orm.demo.imdb.model.Rating;
import st.orm.demo.imdb.model.Rating_;
import st.orm.repository.EntityRepository;
import st.orm.template.PredicateBuilder;
import st.orm.template.WhereBuilder;

public interface MovieRepository extends EntityRepository<Movie, String> {

    /**
     * Movie search with keyset scrolling. Every word of the query must occur
     * in the title, the original title or the name of a lead (one of the
     * first three billed) or the director, ignoring case and accents, so
     * "leon" finds Léon, "matrix reloaded" finds The Matrix Reloaded,
     * "fabuleux destin" finds Amélie and "matrix keanu" finds both Matrix
     * movies; a quoted phrase counts as one word, and % or _ match
     * themselves. A query of words under three letters, which match too many
     * rows anywhere, matches the start of a title instead, so "up" finds Up;
     * once a word reaches three letters, a shorter one is tested only on the
     * movies it found. The database removes the accents from the titles, the
     * names and the query alike ({@link SearchText#folded}), through the
     * expression its trigram indexes are built on.
     * The credits are a semi-join: they supply matches without adding rows,
     * so each movie comes back once without a DISTINCT, each word may match a
     * different credit, and a movie without credits is still found by its
     * title. The condition on the join limits the credits to leads and
     * directors, which the partial index of V1 holds, so a fragment as common
     * as "rob" reads a few thousand index entries instead of every credit of
     * every Robert. The names take no part until a word reaches three letters
     * (withoutFallback), so a short query reads no credits at all.
     * The results are ranked as the suggestions are: a title equal to the
     * query first, a title starting with it next, then the rest. Scroll
     * follows the ranks, so the scrollable orders each rank, by the vote
     * count of the joined rating on the search page ({@link #mostVotedFirst}).
     * The returned Window offers both navigation modes: typed
     * next()/previous() Scrollables for server-side code, and opaque
     * nextCursor()/previousCursor() strings for clients.
     */
    default Window<Movie> searchMovies(String query, Scrollable<Movie> scrollable) {
        String title = searchText(query);
        return select()
                .innerJoin(Rating.class).on(Movie.class)
                .semiJoin(Principal.class).on(Movie.class, MovieRepository::leadOrDirector)
                .where(it -> it.search(
                        title,
                        anywhere(folded(Movie_.primaryTitle)),
                        anywhere(folded(Movie_.originalTitle)),
                        anywhere(folded(Principal_.person.primaryName)).withoutFallback()))
                .orderFirst(it -> titleEquals(it, title))
                .orderFirst(it -> titleStartsWith(it, title))
                .narrow(Movie.class)
                .scroll(scrollable);
    }

    /**
     * Movie suggestions for the search auto-complete, matched and ranked as
     * {@link #searchMovies} ranks them: a title equal to the query first and
     * a title starting with it next, so "napoleon" puts Napoleon above the
     * more popular Napoleon Dynamite; within each rank the vote count orders
     * them, so well-known movies surface first. The rank is computed over the
     * matched rows only, which the sort reads anyway. The box queries on
     * every keystroke, so it uses suggest rather than search: every word
     * matches at the start of a word, so "god" suggests The Godfather and
     * "leon" Léon and the Leonardo DiCaprio movies, but not Napoleon, which
     * the search page finds. Every statement it renders is served by the
     * trigram indexes of V1. A query of words under three letters matches the
     * start of a title, so "up" suggests Up, and reads no credits; once a
     * word reaches three letters, a shorter one is tested only on the movies
     * it found, so in "de niro" "niro" finds the movies and "de" narrows
     * them. The {@link #TITLE_NOISE} words take no part, so "the god"
     * suggests what "god" does, ranked by the whole query, which puts The
     * Godfather first. An input of one letter, or of noise words alone such
     * as "the", suggests nothing.
     */
    default List<Movie> findMovieSuggestions(String query, int limit) {
        String title = searchText(query);
        return select()
                .innerJoin(Rating.class).on(Movie.class)
                .semiJoin(Principal.class).on(Movie.class, MovieRepository::leadOrDirector)
                .where(it -> it.suggest(
                        title,
                        TITLE_NOISE,
                        wordStart(folded(Movie_.primaryTitle)),
                        wordStart(folded(Movie_.originalTitle)),
                        wordStart(folded(Principal_.person.primaryName)).withoutFallback()))
                .orderFirst(it -> titleEquals(it, title))
                .orderFirst(it -> titleStartsWith(it, title))
                .orderByDescending(Rating_.voteCount)
                .limit(limit)
                .getResultList();
    }

    /**
     * All movies in a genre with keyset scrolling. The junction table has a
     * composite key and cannot be scrolled directly, so the scroll runs on
     * the movie's simple primary key, and the junction table is a semi-join:
     * it keeps the movies of the genre without adding rows. The rating is
     * joined so the scrollable can order the genre by its vote count, as the
     * browse page does ({@link #mostVotedFirst}); every imported movie has
     * one, so the inner join drops none.
     */
    default Window<Movie> scrollByGenre(Genre genre, Scrollable<Movie> scrollable) {
        return select()
                .semiJoin(MovieGenre.class).on(Movie.class)
                .innerJoin(Rating.class).on(Movie.class)
                .where(MovieGenre_.genre, EQUALS, genre)
                .narrow(Movie.class)
                .scroll(scrollable);
    }

    /**
     * Movies grouped per decade for the statistics page. The decade bucket
     * is a computed expression, so the SELECT and GROUP BY use a template —
     * still with metamodel column references.
     */
    default List<DecadeMovieCount> countMoviesPerDecade() {
        return select(DecadeMovieCount.class, sql("(${Movie_.startYear} / 10) * 10, COUNT(*)"))
                .where(Movie_.startYear, IS_NOT_NULL)
                .groupBy(sql("(${Movie_.startYear} / 10) * 10"))
                .orderBy(sql("(${Movie_.startYear} / 10) * 10"))
                .getResultList();
    }

    /**
     * Most votes first, then the id, which addresses a row: the order of
     * the search page within each rank and of the browse page. The vote
     * count is a column of the rating {@link #searchMovies} and
     * {@link #scrollByGenre} join.
     */
    static Scrollable<Movie> mostVotedFirst(int size) {
        return Scrollable.of(Movie_.id, size).sortByDescending(Rating_.voteCount);
    }

    /**
     * The words the movie suggestions ignore: the articles and conjunctions most
     * frequent in titles, in English and the catalogue's other main title
     * languages. The trigram index serves them, but they match a large share of
     * the rows and narrow nothing: typed alone they suggest a page of noise, and
     * next to another word that word does the matching. The ranks still compare
     * the whole query, so "the god" puts The Godfather first.
     */
    Set<String> TITLE_NOISE = Set.of(
            "the", "and", "for", "with", "from",    // English
            "les", "des", "une",                    // French
            "der", "das", "und", "ein",             // German
            "los", "las", "del", "una",             // Spanish, Italian
            "het", "een"                            // Dutch
    );

    /** The title or the original title equals the text, ignoring case. */
    private static PredicateBuilder<Data, ?, ?> titleEquals(WhereBuilder<Data, ?, ?> it, String text) {
        return it.where(folded(Movie_.primaryTitle), EQUALS_IGNORE_CASE, text)
                .or(it.where(folded(Movie_.originalTitle), EQUALS_IGNORE_CASE, text));
    }

    /** The title or the original title starts with the text, ignoring case. */
    private static PredicateBuilder<Data, ?, ?> titleStartsWith(WhereBuilder<Data, ?, ?> it, String text) {
        return it.where(folded(Movie_.primaryTitle), STARTS_WITH_IGNORE_CASE, text)
                .or(it.where(folded(Movie_.originalTitle), STARTS_WITH_IGNORE_CASE, text));
    }

    /**
     * The credits a movie is found by: the leads, billed first to third, and the
     * directors. The partial index of migration V1 holds exactly these rows.
     */
    private static PredicateBuilder<Data, ?, ?> leadOrDirector(WhereBuilder<Data, ?, ?> it) {
        return it.where(Principal_.ordering, LESS_THAN_OR_EQUAL, 3)
                .or(it.where(Principal_.category, EQUALS, "director"));
    }
}
