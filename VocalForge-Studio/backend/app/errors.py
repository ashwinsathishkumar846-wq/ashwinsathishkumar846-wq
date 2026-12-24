class VocalForgeError(Exception):
    """A problem with a message the user can act on. `status` is the HTTP status the API answers with."""

    def __init__(self, message: str, status: int = 400, code: str = "error"):
        super().__init__(message)
        self.message, self.status, self.code = message, status, code


class Cancelled(Exception):
    pass
