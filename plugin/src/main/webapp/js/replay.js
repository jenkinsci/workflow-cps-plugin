/**
 * Attaches click behavior to "Replay" buttons to trigger a POST
 * request and show a success or error notification.
 */
Behaviour.specify(
    "button[data-type='replay']",
    "button-replay",
    999,
    (button) => {
        button.addEventListener("click", function (event) {
            const success = button.dataset.buildSuccess;
            const failure = button.dataset.buildFailure;

            fetch(button.dataset.baseUrl + button.dataset.href, {
                method: "post",
                headers: crumb.wrap({
                    Accept: "application/json",
                }),
            })
                .then((rsp) => {
                    if (rsp.status === 200) {
                        notificationBar.show(success, notificationBar.SUCCESS);
                        document.dispatchEvent(
                            new CustomEvent("jenkins:build-scheduled"),
                        );
                        return;
                    }
                    const contentType = rsp.headers.get("content-type") || "";
                    if (contentType.includes("application/json")) {
                        return rsp
                            .json()
                            .then((body) => {
                                notificationBar.show(
                                    (body && body.message) || failure,
                                    notificationBar.ERROR,
                                );
                            })
                            .catch(() => {
                                notificationBar.show(
                                    failure,
                                    notificationBar.ERROR,
                                );
                            });
                    }
                    notificationBar.show(failure, notificationBar.ERROR);
                })
                .catch(() => {
                    notificationBar.show(failure, notificationBar.ERROR);
                });
            event.preventDefault();
        });
    },
);
