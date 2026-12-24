package com.bikesys.bikemgmtsys.dto;

import lombok.Data;
import org.springframework.data.domain.Page;

import java.util.List;
import java.util.function.Function;

/**
 * 统一分页返回结构
 * <p>
 * 不直接把 Spring Data 的 Page 返回给前端：
 * Page 的序列化结构随版本变动且字段名冗长（content/totalElements/…），
 * 这里收敛为固定的 {list, total, page, size, pages}，前端取用更直观。
 *
 * @param <T> 列表元素类型
 */
@Data
public class PageResult<T> {

    /** 当前页数据 */
    private List<T> list;

    /** 总记录数 */
    private long total;

    /** 当前页码（从 1 开始） */
    private int page;

    /** 每页条数 */
    private int size;

    /** 总页数 */
    private int pages;

    /**
     * 由 Spring Data 的 Page 转换而来（页码 +1 还原为前端习惯的从 1 开始）
     *
     * @param page Spring Data 分页结果（可为空页）
     * @return 前端可读的分页结构
     */
    public static <T> PageResult<T> of(Page<T> page) {
        return of(page, Function.identity());
    }

    /**
     * 由 Spring Data 的 Page 转换而来，并逐条做类型转换
     * 用于“实体分页 → DTO 分页”的场景（如车辆列表需额外填充类型名称）
     *
     * @param page   Spring Data 分页结果（元素为源类型）
     * @param mapper 单条元素转换函数
     * @param <S>    源类型（如 Bike）
     * @param <T>    目标类型（如 BikeDTO）
     * @return 前端可读的分页结构
     */
    public static <S, T> PageResult<T> of(Page<S> page, Function<S, T> mapper) {
        PageResult<T> result = new PageResult<>();
        result.setList(page.getContent().stream().map(mapper).toList());
        result.setTotal(page.getTotalElements());
        result.setPage(page.getNumber() + 1);
        result.setSize(page.getSize());
        result.setPages(page.getTotalPages());
        return result;
    }
}
