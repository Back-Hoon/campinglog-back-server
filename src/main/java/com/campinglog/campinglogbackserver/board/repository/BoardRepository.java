package com.campinglog.campinglogbackserver.board.repository;

import com.campinglog.campinglogbackserver.board.entity.Board;
import com.campinglog.campinglogbackserver.member.dto.MemberLikeSummary;
import jakarta.persistence.LockModeType;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.EntityGraph;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.stereotype.Repository;

@Repository
public interface BoardRepository extends JpaRepository<Board, Long> {

    @EntityGraph(attributePaths = "member")
    Optional<Board> findByBoardId(String boardId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from Board b where b.boardId = :boardId")
    Optional<Board> findByBoardIdForUpdate(@Param("boardId") String boardId);

    @EntityGraph(attributePaths = "member")
    Page<Board> findByMemberEmail(String email, Pageable pageable);

    @EntityGraph(attributePaths = "member")
    Page<Board> findByCreatedAtAfter(LocalDateTime from, Pageable pageable);


    @EntityGraph(attributePaths = "member")
    Page<Board> findByTitleContainingIgnoreCase(String title, Pageable pageable);


    @EntityGraph(attributePaths = "member")
    Page<Board> findByCategoryName(String categoryName, Pageable pageable);


    @EntityGraph(attributePaths = "member")
    Page<Board> findByCategoryNameAndTitleContainingIgnoreCase(
        String categoryName, String title, Pageable pageable);

    // 회원별 좋아요 합계 (글 없는 회원도 포함하려면 LEFT JOIN으로 Member 시작)
    @Query("""
           SELECT new com.campinglog.campinglogbackserver.member.dto.MemberLikeSummary(
             m.email,
             COALESCE(SUM(b.likeCount), 0)
           )
           FROM Member m
           LEFT JOIN m.boards b
           GROUP BY m.email
        """)
    List<MemberLikeSummary> sumLikesGroupByMember();

}