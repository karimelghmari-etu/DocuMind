package org.example.documind.dto.document;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class DocumentUpdateDTO {
    @NotBlank
    @Size(max = 255)
    private String title;
}

