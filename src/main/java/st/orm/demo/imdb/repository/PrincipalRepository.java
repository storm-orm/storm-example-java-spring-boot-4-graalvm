package st.orm.demo.imdb.repository;

import static st.orm.template.Templates.sql;
import static st.orm.Operator.EQUALS;
import static st.orm.Operator.IN;
import static st.orm.Operator.NOT_EQUALS;

import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;
import st.orm.Ref;
import st.orm.demo.imdb.model.Movie;
import st.orm.demo.imdb.model.Person;
import st.orm.demo.imdb.model.Principal;
import st.orm.demo.imdb.model.PrincipalPk;
import st.orm.demo.imdb.model.Principal_;
import st.orm.demo.imdb.model.Rating;
import st.orm.demo.imdb.model.Rating_;
import st.orm.repository.EntityRepository;

public interface PrincipalRepository extends EntityRepository<Principal, PrincipalPk> {

    /** The cast and crew of a movie in IMDB billing order. */
    default List<Principal> findCast(Movie movie) {
        return select()
                .where(Principal_.movie, EQUALS, movie)
                .orderBy(Principal_.ordering)
                .getResultList();
    }

    /**
     * A person's filmography sorted by rating, best first. The credit holds
     * the movie as a Ref, so the movie is selected alongside it: the join it
     * needs is the one the rating join already asks for.
     */
    default List<FilmographyEntry> findFilmography(Person person) {
        return select(FilmographyEntry.class, sql("${Principal.class}, ${Movie.class}, ${Rating_.averageRating}"))
                .innerJoin(Rating.class).on(Movie.class)
                .where(Principal_.person, EQUALS, person)
                .orderByDescending(Rating_.averageRating)
                .getResultList();
    }

    /** Movie count and average rating across a person's filmography. */
    default PersonStatistics findStatistics(Person person) {
        return select(PersonStatistics.class, sql("COUNT(*), AVG(${Rating_.averageRating})"))
                .innerJoin(Rating.class).on(Movie.class)
                .where(Principal_.person, EQUALS, person)
                .getSingleResult();
    }

    /**
     * Movies that share cast members with a given movie, ranked by how many
     * cast members they share. The caller passes the cast it already loaded,
     * which turns a self-join into a straightforward aggregation.
     */
    default List<RelatedMovie> findMoviesSharingCast(List<Person> castMembers, Movie excludedMovie, int limit) {
        return select(RelatedMovie.class, sql("${Movie.class}, COUNT(*)"))
                .where(predicate -> predicate.where(Principal_.person, IN, castMembers)
                        .and(predicate.where(Principal_.movie, NOT_EQUALS, excludedMovie)))
                .groupBy(Principal_.movie)
                .orderByDescending(sql("COUNT(*)"))
                .limit(limit)
                .getResultList();
    }

    /**
     * Most prolific actors for the statistics page: COUNT + ORDER BY. The
     * credits are counted per person by their foreign key, which names the
     * column without joining the person table, so the database counts close
     * to half a million acting credits from a partial index (V1) alone and
     * joins nothing. Only the people who made the list are then loaded, in
     * one query; joining every person before counting took four times as long.
     * That query returns them in no set order, so each is looked up by its ref
     * to keep the order of the counts.
     */
    default List<ProlificActor> findMostProlificActors(int limit) {
        List<ActingCreditCount> counts = select(ActingCreditCount.class, sql("${Principal_.person}, COUNT(*)"))
                .where(Principal_.category, IN, List.of("actor", "actress"))
                .groupBy(Principal_.person)
                .orderByDescending(sql("COUNT(*)"))
                .limit(limit)
                .getResultList();
        Map<Ref<Person>, Person> people = orm().entity(Person.class)
                .findAllByRef(counts.stream().map(ActingCreditCount::person).toList())
                .stream()
                .collect(Collectors.toMap(Ref::of, Function.identity()));
        return counts.stream()
                .map(count -> new ProlificActor(people.get(count.person()), count.creditCount()))
                .toList();
    }
}
