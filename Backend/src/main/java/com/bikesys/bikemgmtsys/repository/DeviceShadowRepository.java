package com.bikesys.bikemgmtsys.repository;

import com.bikesys.bikemgmtsys.entity.DeviceShadow;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.List;

/**
 * 设备影子数据访问层
 * <p>
 * 主键即 deviceId（一个设备一行），因此本接口有意不继承 JpaSpecificationExecutor ——
 * 影子表永远只有「按设备取一行」这一种访问方式，不存在需要动态拼接的多条件列表查询。
 * 这与项目中其他面向列表的仓库不同，是表结构本身决定的，不是遗漏。
 */
public interface DeviceShadowRepository extends JpaRepository<DeviceShadow, Long> {

    /**
     * 批量按设备ID查询影子
     * <p>
     * 用于列表页一次性取回多台设备的最新状态，避免逐个设备查询造成 N+1。
     * 例如设备列表页展示 20 条记录，用一次 IN 查询代替 20 次单条查询。
     *
     * @param deviceIds 设备ID集合
     * @return 命中的影子记录（数量可能少于传入的 ID 数：从未上报过的设备没有影子）
     */
    List<DeviceShadow> findByDeviceIdIn(List<Long> deviceIds);

    /**
     * 删除指定设备的影子
     * 设备删除时一并清理，避免留下无归属的影子行
     *
     * @param deviceId 设备ID
     */
    void deleteByDeviceId(Long deviceId);
}
