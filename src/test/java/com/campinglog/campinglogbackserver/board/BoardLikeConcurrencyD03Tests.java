package com.campinglog.campinglogbackserver.board;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.verify;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.campinglog.campinglogbackserver.board.dto.request.RequestAddBoard;
import com.campinglog.campinglogbackserver.board.dto.request.RequestAddLike;
import com.campinglog.campinglogbackserver.board.entity.BoardLike;
import com.campinglog.campinglogbackserver.board.exception.AlreadyLikedError;
import com.campinglog.campinglogbackserver.board.exception.BoardNotFoundError;
import com.campinglog.campinglogbackserver.board.exception.NotLikedError;
import com.campinglog.campinglogbackserver.board.repository.LikeRepository;
import com.campinglog.campinglogbackserver.board.service.BoardService;
import com.campinglog.campinglogbackserver.member.entity.Member;
import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.persistence.EntityManager;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.RepeatedTest;
import org.junit.jupiter.api.RepetitionInfo;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest
@AutoConfigureMockMvc
class BoardLikeConcurrencyD03Tests {

    @Autowired BoardService service;
    @Autowired EntityManager em;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate tx;
    @Autowired MockMvc mvc;
    @Autowired ObjectMapper json;
    String boardId;
    Long pk;

    private String email(int user) {
        return "d03-" + user + "@example.test";
    }

    @BeforeEach
    void seed() {
        // 작업 스레드가 독립된 트랜잭션에서 읽도록 먼저 커밋한다.
        tx.executeWithoutResult(status -> {
            for (int i = 0; i < 20; i++) {
                em.persist(Member.builder().email(email(i)).nickname("user" + i)
                    .name("tester").birthday(LocalDate.of(2000, 1, 1))
                    .phoneNumber("010-0000-0000").password("dummy").build());
            }
            var board = service.addBoard(RequestAddBoard.builder().title("D03").content("D03")
                .categoryName("후기").email(email(0)).build());
            boardId = board.getBoardId();
            pk = board.getId();
        });
    }

    @AfterEach
    void cleanup() {
        tx.executeWithoutResult(status -> {
            jdbc.update("delete from board_like where board_id = ?", pk);
            jdbc.update("delete from board where id = ?", pk);
            for (int i = 0; i < 20; i++) {
                jdbc.update("delete from members where email = ?", email(i));
            }
        });
    }

    private void seedLikes(int count) {
        for (int i = 0; i < count; i++) {
            service.addLike(boardId, RequestAddLike.builder().email(email(i)).build());
        }
    }

    private record Toggle(int user, boolean add) {}

    private MvcResult toggle(String id, Toggle op) throws Exception {
        return mvc.perform(requestFor(id, op)).andReturn();
    }

    private MockHttpServletRequestBuilder requestFor(String id, Toggle op) {
        String path = "/api/boards/" + id + "/likes";
        var request = op.add ? post(path).contentType("application/json").content("{}") : delete(path);
        var auth = new UsernamePasswordAuthenticationToken(email(op.user), null,
            AuthorityUtils.createAuthorityList("ROLE_USER"));
        return request.with(authentication(auth));
    }

    private List<MvcResult> race(int threads, IntFunction<Toggle> operation) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        var ready = new CountDownLatch(threads);
        var start = new CountDownLatch(1);
        List<Future<MvcResult>> jobs = new ArrayList<>();
        try {
            for (int i = 0; i < threads; i++) {
                Toggle op = operation.apply(i);
                jobs.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    return toggle(boardId, op);
                }));
            }
            assertThat(ready.await(10, TimeUnit.SECONDS)).isTrue();
            start.countDown();
            List<MvcResult> results = new ArrayList<>();
            for (var job : jobs) {
                results.add(job.get(30, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
            assertThat(pool.awaitTermination(10, TimeUnit.SECONDS)).isTrue();
        }
    }

    private void verifyRace(String name, RepetitionInfo rep, List<MvcResult> results,
        Map<Integer, Integer> expected, int expectedRows) throws Exception {
        Map<Integer, Integer> counts = new TreeMap<>();
        int negatives = 0;
        for (var result : results) {
            var response = result.getResponse();
            int code = response.getStatus();
            counts.merge(code, 1, Integer::sum);
            if (code == 409) {
                assertThat(result.getResolvedException()).isInstanceOf(AlreadyLikedError.class);
            } else if (code == 400) {
                assertThat(result.getResolvedException()).isInstanceOf(NotLikedError.class);
            } else if (code == 200 || code == 201) {
                var body = json.readTree(response.getContentAsByteArray());
                if (body.required("likeCount").asInt() < 0) {
                    negatives++;
                }
            }
        }
        int rows = jdbc.queryForObject("select count(*) from board_like where board_id = ?",
            Integer.class, pk);
        int likes = jdbc.queryForObject("select like_count from board where id = ?", Integer.class, pk);
        System.out.printf("D03|%s|%d|%s|rows=%d|likes=%d|delta=%d|negative=%d%n",
            name, rep.getCurrentRepetition(), counts, rows, likes, likes - rows, negatives);
        assertThat(counts).containsExactlyInAnyOrderEntriesOf(expected);
        assertThat(negatives).isZero();
        assertThat(rows).isEqualTo(expectedRows);
        assertThat(likes).isEqualTo(rows);
        assertThat(service.getLikes(boardId).getLikeCount()).isEqualTo(rows);
    }

    @RepeatedTest(3)
    void w1DuplicateAdd(RepetitionInfo rep) throws Exception {
        verifyRace("W1", rep, race(10, i -> new Toggle(0, true)), Map.of(201, 1, 409, 9), 1);
    }

    @RepeatedTest(3)
    void w2DuplicateDelete(RepetitionInfo rep) throws Exception {
        seedLikes(1);
        verifyRace("W2", rep, race(10, i -> new Toggle(0, false)), Map.of(200, 1, 400, 9), 0);
    }

    @RepeatedTest(3)
    void w3DistinctAdds(RepetitionInfo rep) throws Exception {
        verifyRace("W3", rep, race(20, i -> new Toggle(i, true)), Map.of(201, 20), 20);
    }

    @RepeatedTest(3)
    void w4Mixed(RepetitionInfo rep) throws Exception {
        seedLikes(10);
        verifyRace("W4", rep, race(20, i -> new Toggle(i, i >= 10)), Map.of(200, 10, 201, 10), 10);
    }

    @Test
    void httpContracts() throws Exception {
        var add = new Toggle(0, true);
        var remove = new Toggle(0, false);
        for (var op : List.of(add, remove)) {
            var missing = toggle("missing", op);
            assertThat(missing.getResponse().getStatus()).isEqualTo(404);
            assertThat(missing.getResolvedException()).isInstanceOf(BoardNotFoundError.class);
        }
        assertThat(toggle(boardId, add).getResponse().getStatus()).isEqualTo(201);
        var duplicate = toggle(boardId, add);
        assertThat(duplicate.getResponse().getStatus()).isEqualTo(409);
        assertThat(duplicate.getResolvedException()).isInstanceOf(AlreadyLikedError.class);
        assertThat(service.getLikes(boardId).getLikeCount()).isOne();
        assertThat(toggle(boardId, remove).getResponse().getStatus()).isEqualTo(200);
        var absent = toggle(boardId, remove);
        assertThat(absent.getResponse().getStatus()).isEqualTo(400);
        assertThat(absent.getResolvedException()).isInstanceOf(NotLikedError.class);
        assertThat(service.getLikes(boardId).getLikeCount()).isZero();
    }

    @Test
    void deleteDoesNotDecrementBelowZero() throws Exception {
        seedLikes(1);
        jdbc.update("update board set like_count = 0 where id = ?", pk);
        assertThat(toggle(boardId, new Toggle(0, false)).getResponse().getStatus()).isEqualTo(200);
        assertThat(service.getLikes(boardId).getLikeCount()).isZero();
        assertThat(jdbc.queryForObject("select count(*) from board_like where board_id = ?",
            Integer.class, pk)).isZero();
    }

    @Nested
    class UniqueConstraint {
        @MockitoSpyBean LikeRepository likes;

        @Test
        void duplicateInsertIsTranslatedToConflict(@Autowired MockMvc nestedMvc) throws Exception {
            seedLikes(1);
            // 사전 조회만 우회하고 실제 H2 INSERT로 복합 유니크 위반을 일으킨다.
            doReturn(false).when(likes).existsByBoard_IdAndMember_Email(pk, email(0));
            var duplicate = nestedMvc.perform(requestFor(boardId, new Toggle(0, true))).andReturn();
            verify(likes).saveAndFlush(any(BoardLike.class));
            assertThat(duplicate.getResponse().getStatus()).isEqualTo(409);
            assertThat(duplicate.getResolvedException()).isInstanceOf(AlreadyLikedError.class);
            assertThat(service.getLikes(boardId).getLikeCount()).isOne();
            assertThat(jdbc.queryForObject("select count(*) from board_like where board_id = ?",
                Integer.class, pk)).isOne();
        }
    }
}
