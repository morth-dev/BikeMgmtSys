package com.bikesys.bikemgmtsys.controller;

import com.bikesys.bikemgmtsys.service.BikeService;
import org.springframework.web.bind.annotation.RestController;


@RestController
public class BikeContorller {
    private final BikeService bikeService;

    public BikeContorller(BikeService bikeService){
        this.bikeService=bikeService;
    }
}
