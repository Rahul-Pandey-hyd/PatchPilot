"use strict";
const refresh = document.querySelector('meta[name="patchpilot-refresh"]');
if (refresh) {
    window.setTimeout(() => {
        if (!document.hidden) {
            window.location.reload();
        }
    }, Number(refresh.content) * 1000);
    document.addEventListener("visibilitychange", () => {
        if (!document.hidden) {
            window.location.reload();
        }
    });
}
const severity = document.querySelector("#severity-filter");
if (severity) {
    severity.addEventListener("change", () => {
        document.querySelectorAll("[data-severity]").forEach(row => {
            row.hidden = severity.value !== "" && row.dataset.severity !== severity.value;
            if (row.hidden) {
                row.querySelectorAll('input[type="checkbox"]').forEach(input => { input.checked = false; });
            }
        });
    });
}
