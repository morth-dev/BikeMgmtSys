package com.bikesys.bikemgmtsys.service;

import com.bikesys.bikemgmtsys.entity.Bike;
import com.bikesys.bikemgmtsys.repository.BTypeRepository;
import com.bikesys.bikemgmtsys.repository.BikeRepository;
import jakarta.transaction.Transactional;
import org.springframework.stereotype.Service;

import java.util.List;

@Service
public class BikeService {

    private final BikeRepository bikeRepository;
    private final BTypeRepository bTypeRepository;

    public BikeService(BikeRepository bikeRepository, BTypeRepository bTypeRepository) {
        this.bikeRepository = bikeRepository;
        this.bTypeRepository = bTypeRepository;
    }

    /**
     * 单车入库（新增一辆车）
     * 依次执行：编号非空校验 → 编号去空格 → 编号查重 → 类型校验 → 状态缺省补 0
     *
     * @param bike 待入库车辆（bikeNo、typeId 必填）
     * @return 保存后带自增主键的车辆
     */
    public Bike addBike(Bike bike) {
        // ① 入参非空 + bikeNo 非空校验
        if (bike == null || bike.getBikeNo() == null || bike.getBikeNo().trim().isEmpty()) {
            throw new RuntimeException("车辆编号不能为空");
        }
        // 去除前后空格
        bike.setBikeNo(bike.getBikeNo().trim());

        // ② bikeNo 查重（数据库层面编号唯一，提前拦截更友好）
        if (bikeRepository.existsByBikeNo(bike.getBikeNo())) {
            throw new RuntimeException("车辆编号已存在");
        }

        // ③ typeId 非空校验（外键，关联 bike_type.id）
        if (bike.getTypeId() == null) {
            throw new RuntimeException("车辆类型不能为空");
        }

        // ④ status 缺省为 0（空闲可租）
        if (bike.getStatus() == null) {
            bike.setStatus(0);
        }

        // 保存数据库
        return bikeRepository.save(bike);
    }

    /**
     * 批量新增自行车
     * 规则：
     * 1. 一条失败，整个批次回滚（@Transactional）
     * 2. 全部成功才提交
     * 3. 返回成功数量（与传入条数一致）
     *
     * @param bikes 待入库车辆列表
     * @return 成功入库数量
     */
    @Transactional
    public int batchAddBike(List<Bike> bikes) {
        if (bikes == null || bikes.isEmpty()) {
            throw new RuntimeException("批量录入数据不能为空");
        }
        int successCount = 0;
        for (Bike bike : bikes) {
            addBike(bike); // 逐条走完整校验，重复编号/类型缺失等会抛异常 → 整个批次回滚
            successCount++;
        }
        return successCount;
    }
}
