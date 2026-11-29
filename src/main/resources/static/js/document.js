/*
 * Document page: the Print button.
 * PDF and text: print the file shown in the frame (same origin, so the page can ask it to print).
 * If the browser's PDF viewer refuses, open the file in a new tab, where Ctrl+P works.
 * Word files: print our reader view (app.css hides everything else when printing).
 */
document.addEventListener("DOMContentLoaded", () => {
    const button = document.getElementById("printDocument");
    if (!button) return;

    button.addEventListener("click", () => {
        const frame = document.getElementById("documentFrame");

        if (button.dataset.viewable === "true" && frame) {
            try {
                frame.contentWindow.focus();
                frame.contentWindow.print();
                return;
            } catch (error) {
                window.open(button.dataset.fileUrl, "_blank", "noopener");
                return;
            }
        }

        window.print();
    });
});

/*
 * Document page: Rename. The title is replaced by a small form; Cancel or Escape puts it back.
 * Saving is a normal form POST to /documents/{id}/rename, validated again on the server.
 */
document.addEventListener("DOMContentLoaded", () => {
    const toggle = document.getElementById("renameToggle");
    const form = document.getElementById("renameForm");
    const titleRow = document.getElementById("docTitleRow");
    const input = document.getElementById("renameTitle");
    const cancel = document.getElementById("renameCancel");
    if (!toggle || !form || !titleRow || !input) return;

    const original = input.value;

    function openForm() {
        titleRow.hidden = true;
        form.hidden = false;
        toggle.setAttribute("aria-expanded", "true");
        input.focus();
        input.select();
    }

    function closeForm() {
        input.value = original;
        input.setCustomValidity("");
        form.hidden = true;
        titleRow.hidden = false;
        toggle.setAttribute("aria-expanded", "false");
        toggle.focus();
    }

    toggle.addEventListener("click", openForm);
    if (cancel) cancel.addEventListener("click", closeForm);
    input.addEventListener("keydown", (event) => {
        if (event.key === "Escape") closeForm();
    });

    // Same rule as the server (@NotBlank): spaces alone are not a title.
    form.addEventListener("submit", (event) => {
        if (!input.value.trim()) {
            event.preventDefault();
            input.setCustomValidity("Please enter a title.");
            input.reportValidity();
        }
    });
    input.addEventListener("input", () => input.setCustomValidity(""));
});
