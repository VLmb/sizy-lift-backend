package com.sizylift.backend.photo.dto;

import java.util.UUID;

public record AvatarVersion(UUID version, boolean deleted) {}
