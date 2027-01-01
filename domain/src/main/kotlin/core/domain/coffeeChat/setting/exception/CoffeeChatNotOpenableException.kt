package core.domain.coffeeChat.setting.exception

/** 가능한 시간이 한 줄도 없는데 커피챗을 열려고 했다. 호출 측이 오류 코드로 바꾼다. */
class CoffeeChatNotOpenableException : RuntimeException("coffee chat cannot be opened without available times")
