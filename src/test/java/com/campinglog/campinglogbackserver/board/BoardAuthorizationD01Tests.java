package com.campinglog.campinglogbackserver.board;

import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;

import com.campinglog.campinglogbackserver.board.dto.request.*;
import com.campinglog.campinglogbackserver.board.exception.*;
import com.campinglog.campinglogbackserver.board.service.BoardService;
import com.campinglog.campinglogbackserver.member.entity.Member;
import jakarta.persistence.EntityManager;
import java.time.LocalDate;
import java.util.*;
import org.junit.jupiter.api.*;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;

@SpringBootTest(properties = "spring.jpa.properties.hibernate.session_factory.statement_inspector=com.campinglog.campinglogbackserver.board.BoardAuthorizationD01Tests$Sql")
@AutoConfigureMockMvc
class BoardAuthorizationD01Tests {
    @MockitoSpyBean BoardService service;
    @Autowired EntityManager em;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate tx;
    @Autowired MockMvc mvc;

    static final String U1 = "one@test.com", U2 = "two@test.com", U3 = "three@test.com";
    String a, b, x;

    @BeforeEach
    void seed() {
        tx.executeWithoutResult(status -> {
            for (String email : List.of(U1, U2, U3)) {
                em.persist(Member.builder().email(email).nickname(email.substring(0, 3))
                    .name("tester").birthday(LocalDate.of(2000, 1, 1))
                    .phoneNumber("010-0000-0000").password("dummy").build());
            }
            a = board("A");
            b = board("B");
            x = comment();
            service.addLike(a, RequestAddLike.builder().email(U3).build());
        });
    }

    String board(String name) {
        return service.addBoard(RequestAddBoard.builder().title(name).content(name)
            .categoryName("후기").email(U1).build()).getBoardId();
    }

    String comment() {
        return service.addComment(a, RequestAddComment.builder().content("X").email(U2).build())
            .getCommentId();
    }

    @AfterEach
    void cleanup() {
        tx.executeWithoutResult(status -> {
            for (String table : List.of("board_like", "comment", "board", "members")) {
                jdbc.update("delete from " + table + " where email in (?,?,?)", U1, U2, U3);
            }
        });
    }

    Map<String, Map<String, Object>> snapshot() {
        return tx.execute(status -> {
            Map<String, Map<String, Object>> rows = new TreeMap<>();
            for (String table : List.of("board", "comment", "board_like")) {
                for (var row : jdbc.queryForList("select * from " + table)) {
                    String key = switch (table) {
                        case "board" -> row.get("board_id").equals(a) ? "A" : "B";
                        case "comment" -> "X" + row.get("comment_id");
                        default -> "like";
                    };
                    assertThat(rows.put(key, row)).isNull();
                }
            }
            return rows;
        });
    }

    enum Op { BOARD, EDIT, REMOVE }
    record Case(Op op, String actor, boolean http) {}

    static List<Case> cases() {
        List<Case> cases = new ArrayList<>();
        for (var op : Op.values()) {
            for (String actor : List.of(U1, U2, U3, "anonymous", "null", "blank",
                    "missingBoard", "missingComment", "wrongParent")) {
                if (op == Op.BOARD && List.of("missingComment", "wrongParent").contains(actor)) continue;
                for (boolean http : List.of(true, false)) cases.add(new Case(op, actor, http));
            }
        }
        return cases;
    }

    void invoke(Op op, String id, String cid, String email) {
        switch (op) {
            case BOARD -> service.deleteBoard(id, email);
            case EDIT -> service.updateComment(id, cid, RequestSetComment.builder().content("Y").build(), email);
            case REMOVE -> service.deleteComment(id, cid, email);
        }
    }

    @ParameterizedTest
    @MethodSource("cases")
    void authorization(Case c) throws Exception {
        String email = switch (c.actor) {
            case "anonymous", "null" -> null;
            case "blank" -> " ";
            case "missingBoard", "missingComment", "wrongParent" -> U2;
            default -> c.actor;
        };
        String id = switch (c.actor) {
            case "missingBoard" -> "absent";
            case "wrongParent" -> b;
            default -> a;
        };
        String cid = c.actor.equals("missingComment") ? "absent" : x;
        var expected = snapshot();
        assertThat(expected).containsOnlyKeys("A", "B", "X" + x, "like");
        assertThat(expected.get("A")).containsEntry("comment_count", 1).containsEntry("like_count", 1);
        clearInvocations(service);
        int code = 0;
        Throwable error;
        if (c.http) {
            String path = "/api/boards/" + id + (c.op == Op.BOARD ? "" : "/comments/" + cid);
            var request = c.op == Op.EDIT ? put(path).contentType("application/json")
                .content("{\"content\":\"Y\",\"email\":\"" + U2 + "\"}") : delete(path);
            if (!c.actor.equals("anonymous")) {
                request.with(authentication(new UsernamePasswordAuthenticationToken(email, null,
                    AuthorityUtils.createAuthorityList("ROLE_USER"))));
            }
            var result = mvc.perform(request).andReturn();
            code = result.getResponse().getStatus();
            error = result.getResolvedException();
        } else {
            error = catchThrowable(() -> invoke(c.op, id, cid, email));
        }
        var actual = snapshot();
        boolean entered = !mockingDetails(service).getInvocations().isEmpty();
        long changed = expected.keySet().stream()
            .filter(k -> !expected.get(k).equals(actual.get(k))).count();
        System.out.printf("D01|%s|%s|%s|%s|%s|%s|%s%n", c.actor, c.op, c.http ? "HTTP" : "service",
            code, error == null ? "-" : error.getClass().getSimpleName(), entered, changed);
        boolean anonymous = c.http && c.actor.equals("anonymous");
        boolean allowed = (c.op == Op.BOARD ? U1 : U2).equals(c.actor);
        assertThat(entered).isEqualTo(!anonymous);
        if (anonymous) {
            assertThat(code).isEqualTo(302);
        } else if (allowed) {
            assertThat(error).isNull();
            if (c.http) assertThat(code).isEqualTo(c.op == Op.BOARD ? 204 : 200);
            expectChange(expected, c.op);
        } else {
            if (c.http) assertThat(code).isEqualTo(c.actor.startsWith("missing") ? 404 : 403);
            Class<?> type = switch (c.actor) {
                case "missingBoard" -> BoardNotFoundError.class;
                case "missingComment" -> CommentNotFoundError.class;
                default -> NotYourBoardError.class;
            };
            assertThat(error).isInstanceOf(type);
        }
        assertThat(actual).isEqualTo(expected);
    }

    void expectChange(Map<String, Map<String, Object>> rows, Op op) {
        switch (op) {
            case BOARD -> rows.keySet().removeIf(key -> !key.equals("B"));
            case EDIT -> rows.get("X" + x).put("content", "Y");
            case REMOVE -> {
                rows.remove("X" + x);
                rows.get("A").put("comment_count", 0);
            }
        }
    }

    @ParameterizedTest
    @org.junit.jupiter.params.provider.EnumSource(value = Op.class, names = {"BOARD", "REMOVE"})
    void initializedMemberCollectionsReproducePreExistingRetainedRows(Op op) {
        var expected = snapshot();
        tx.executeWithoutResult(status -> {
            for (String email : List.of(U1, U2, U3)) {
                Member member = em.find(Member.class, email);
                member.getBoards().size();
                member.getComments().size();
                member.getBoard_like().size();
            }
            invoke(op, a, x, op == Op.BOARD ? U1 : U2);
            em.flush();
            em.clear();
        });
        // Baseline characterization only. Member cascade retains deleted rows.
        if (op == Op.REMOVE) expected.get("A").put("comment_count", 0);
        assertThat(snapshot()).isEqualTo(expected);
    }

    public static class Sql implements org.hibernate.resource.jdbc.spi.StatementInspector {
        static final ThreadLocal<List<String>> statements = new ThreadLocal<>();

        public String inspect(String sql) {
            if (statements.get() != null) statements.get().add(sql.split(" ")[0]);
            return sql;
        }
    }

    @Test
    void deleteWithThreeComments() {
        comment();
        comment();
        var expected = snapshot();
        assertThat(expected).hasSize(6);
        var stats = em.getEntityManagerFactory().unwrap(org.hibernate.SessionFactory.class)
            .getStatistics();
        boolean enabled = stats.isStatisticsEnabled();
        stats.setStatisticsEnabled(true);
        long prepared = stats.getPrepareStatementCount();
        Sql.statements.set(new ArrayList<>());
        try {
            service.deleteBoard(a, U1);
            long count = stats.getPrepareStatementCount() - prepared;
            System.out.println("D01 SQL " + Sql.statements.get() + " prepared=" + count);
            assertThat(count).isEqualTo(Sql.statements.get().size());
        } finally {
            Sql.statements.remove();
            stats.setStatisticsEnabled(enabled);
        }
        expectChange(expected, Op.BOARD);
        assertThat(snapshot()).isEqualTo(expected);
    }
}
